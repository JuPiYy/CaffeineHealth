package com.uc.caffeine.sync

import android.content.Context
import androidx.room.withTransaction
import com.uc.caffeine.data.CaffeineDatabase
import com.uc.caffeine.data.SettingsRepository
import com.uc.caffeine.data.model.SyncMeta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class SyncSummary(val pushed: Int, val received: Int)

/**
 * Full-snapshot multi-device sync against the contract in [SyncHttpClient].
 *
 * Record identity: consumption entries use their syncUuid (new entries get a random UUID at
 * construction; legacy rows with NULL get a deterministic "legacy-<sha256 of canonical
 * payload>" fingerprint here, so identical old histories restored on two devices converge on
 * the same record instead of duplicating); custom drinks use their backup-stable itemId;
 * settings are a singleton record.
 *
 * How local changes are detected without touching every CRUD call site: a [SyncMeta] row
 * stores the version tuple last sent/received plus a hash of the canonical payload. At
 * snapshot time the current payload hash is compared against the stored hash — different
 * means a local addition/edit, a missing row with a live meta means a local delete
 * (tombstone). Records applied from a remote snapshot are written together with the remote
 * tuple and the post-apply hash, so they are never re-detected as new local changes.
 * The settings singleton is the one exception on a device that has never synced: untouched
 * factory defaults are not a local change, so a fresh device uploads no settings record and
 * bootstraps from the authoritative remote snapshot instead of overwriting it (issue #3).
 *
 * Edits that happen while the network call is in flight are re-detected inside the same
 * Room transaction that applies the remote response, so they participate in the conflict
 * rule instead of being overwritten or duplicated.
 *
 * Conflict rule (identical on client and server): per (collection, recordId) the
 * lexicographically higher tuple (updatedAtMillis, revision, deviceId, changeId) wins. On an
 * exact tie the server keeps its first-stored value and returns it as authoritative, so the
 * apply path applies the remote record at >= — that is what makes both sides converge.
 */
class SyncEngine(
    private val appContext: Context,
    private val db: CaffeineDatabase,
    private val settingsRepo: SettingsRepository,
    private val config: SyncConfigStore,
    private val tokens: SyncTokenStore,
) {
    private val logDao = db.consumptionLogDao()
    private val presetDao = db.drinkPresetDao()
    private val unitDao = db.drinkUnitDao()
    private val metaDao = db.syncMetaDao()

    fun isLoggedIn(): Boolean = tokens.isLoggedIn()

    suspend fun register(email: String, password: String): SyncAuthResult = syncMutex.withLock {
        val client = SyncHttpClient(config.serverUrl)
        val result = withContext(Dispatchers.IO) { client.register(email.trim(), password) }
        onAuthSuccess(result, email.trim())
        result
    }

    suspend fun login(email: String, password: String): SyncAuthResult = syncMutex.withLock {
        val client = SyncHttpClient(config.serverUrl)
        val result = withContext(Dispatchers.IO) { client.login(email.trim(), password) }
        onAuthSuccess(result, email.trim())
        result
    }

    private fun onAuthSuccess(result: SyncAuthResult, email: String) {
        tokens.save(result.token, result.userId, email)
        config.lastError = null
        if (config.autoSyncEnabled) SyncScheduler.schedule(appContext)
    }

    /** Local logout always happens; the server call is best-effort. */
    suspend fun logout() = syncMutex.withLock {
        val token = tokens.loadToken()
        if (token != null && config.serverUrl.isNotBlank()) {
            runCatching {
                withContext(Dispatchers.IO) { SyncHttpClient(config.serverUrl).logout(token) }
            }
        }
        tokens.clear()
        SyncScheduler.cancel(appContext)
        config.lastError = null
    }

    /** Called when the server rejected the token (401): fail closed and stop background sync. */
    suspend fun handleAuthFailure() = syncMutex.withLock {
        tokens.clear()
        SyncScheduler.cancel(appContext)
        config.lastError = SyncError.AUTH.name
    }

    /**
     * Deletes the server account, all tokens and all sync data (DELETE /v1/account).
     * Only after the server confirms are local credentials cleared and the periodic
     * sync cancelled; a server error keeps the local login and propagates to the UI.
     * Local app data (Room, settings) is deliberately NOT deleted.
     */
    suspend fun deleteAccount() = syncMutex.withLock {
        val token = tokens.loadToken() ?: throw SyncException(SyncError.NOT_LOGGED_IN)
        withContext(Dispatchers.IO) { SyncHttpClient(config.serverUrl).deleteAccount(token) }
        tokens.clear()
        SyncScheduler.cancel(appContext)
        config.lastError = null
    }

    suspend fun syncNow(): SyncSummary = syncMutex.withLock {
        val token = tokens.loadToken() ?: throw SyncException(SyncError.NOT_LOGGED_IN)
        val deviceId = config.deviceId()
        val client = SyncHttpClient(config.serverUrl)
        val outgoing = buildOutgoingSnapshot(System.currentTimeMillis(), deviceId)
        val response = withContext(Dispatchers.IO) { client.pushSnapshot(token, deviceId, outgoing) }
        // Reject the whole response before applying anything if a known record is malformed.
        validateRemoteRecords(response.records)
        applyAuthoritative(response.records, System.currentTimeMillis(), deviceId)
        config.lastSuccessMillis = System.currentTimeMillis()
        config.lastError = null
        SyncSummary(pushed = outgoing.size, received = response.records.size)
    }

    /**
     * Validates every known record of the authoritative response up front: payloads must
     * parse, a customDrink's recordId must equal its payload itemId, and a remote custom
     * drink must not collide with a bundled catalog itemId. Any violation aborts the sync
     * with [SyncError.INVALID_RESPONSE] before local data is touched.
     */
    private suspend fun validateRemoteRecords(records: List<SyncRecord>) {
        for (record in records) {
            if (record.deleted) continue
            val payload = record.payload
                ?: throw SyncException(SyncError.INVALID_RESPONSE, detail = "Live record without payload")
            when (record.collection) {
                SyncCollections.CONSUMPTION ->
                    SyncPayloads.parseConsumptionPayload(payload, record.recordId)
                SyncCollections.CUSTOM_DRINK -> {
                    val parsed = SyncPayloads.parseCustomDrinkPayload(payload)
                    if (parsed.preset.itemId != record.recordId) {
                        throw SyncException(
                            SyncError.INVALID_RESPONSE,
                            detail = "customDrink recordId does not match payload itemId",
                        )
                    }
                    val local = presetDao.getPresetByItemId(record.recordId)
                    if (local != null && !local.isCustom) {
                        throw SyncException(
                            SyncError.INVALID_RESPONSE,
                            detail = "customDrink collides with a catalog itemId",
                        )
                    }
                }
                SyncCollections.SETTINGS ->
                    SyncPayloads.parseSettingsPayload(payload)
            }
        }
    }

    /**
     * Builds the full local snapshot, bumping version tuples for everything that changed
     * locally since the last snapshot. Runs in one Room transaction.
     */
    private suspend fun buildOutgoingSnapshot(nowMillis: Long, deviceId: String): List<SyncRecord> =
        db.withTransaction {
            buildList {
                addAll(detectConsumptionChanges(nowMillis, deviceId))
                addAll(detectCustomDrinkChanges(nowMillis, deviceId))
                // Null on a fresh device with untouched defaults: nothing to upload (issue #3).
                detectSettingsChange(nowMillis, deviceId)?.let { add(it) }
            }
        }

    private suspend fun detectConsumptionChanges(nowMillis: Long, deviceId: String): List<SyncRecord> {
        val records = mutableListOf<SyncRecord>()
        val metas = metaDao.getAllForCollection(SyncCollections.CONSUMPTION).associateBy { it.recordId }
        val seen = mutableSetOf<String>()
        for (entry in logDao.getManualEntriesOnce()) {
            var uuid = entry.syncUuid
            val payload = SyncPayloads.consumptionPayload(entry)
            if (uuid.isNullOrBlank()) {
                // Legacy row (pre-sync data or an old backup without ids): derive a
                // deterministic identity from the full canonical payload so the same old
                // row on another device maps to the same record.
                val fingerprint = SyncPayloads.legacyConsumptionRecordId(entry)
                val owner = logDao.getEntryBySyncUuid(fingerprint)
                if (owner != null && owner.id != entry.id) {
                    // Truly identical legacy rows on one device are indistinguishable by
                    // content; never merge two distinct rows into one record. This row
                    // stays local-only until it is edited (documented limit).
                    continue
                }
                uuid = fingerprint
                logDao.setSyncUuid(entry.id, uuid)
            }
            seen += uuid
            val hash = payloadHash(payload)
            val meta = metas[uuid]
            val version = when {
                meta == null -> bump(null, nowMillis, deviceId).also {
                    upsertMeta(SyncCollections.CONSUMPTION, uuid, it, deleted = false, hash)
                }
                meta.deleted -> bump(meta.version(), nowMillis, deviceId).also {
                    // Row exists again after a tombstone (e.g. undo): a fresh local change.
                    upsertMeta(SyncCollections.CONSUMPTION, uuid, it, deleted = false, hash)
                }
                meta.contentHash != hash -> bump(meta.version(), nowMillis, deviceId).also {
                    upsertMeta(SyncCollections.CONSUMPTION, uuid, it, deleted = false, hash)
                }
                else -> meta.version()
            }
            records += SyncRecord(SyncCollections.CONSUMPTION, uuid, version, deleted = false, payload)
        }
        for (meta in metas.values) {
            if (meta.recordId in seen) continue
            if (meta.deleted) {
                records += SyncRecord(
                    SyncCollections.CONSUMPTION, meta.recordId, meta.version(), deleted = true, payload = null
                )
            } else {
                // Row is gone but the meta is live: a local delete becomes a tombstone.
                val version = bump(meta.version(), nowMillis, deviceId)
                upsertMeta(SyncCollections.CONSUMPTION, meta.recordId, version, deleted = true, hash = "")
                records += SyncRecord(
                    SyncCollections.CONSUMPTION, meta.recordId, version, deleted = true, payload = null
                )
            }
        }
        return records
    }

    private suspend fun detectCustomDrinkChanges(nowMillis: Long, deviceId: String): List<SyncRecord> {
        val records = mutableListOf<SyncRecord>()
        val metas = metaDao.getAllForCollection(SyncCollections.CUSTOM_DRINK).associateBy { it.recordId }
        val seen = mutableSetOf<String>()
        for (preset in presetDao.getCustomPresets()) {
            // The backup-stable itemId is the record identity; no separate sync id exists.
            val itemId = preset.itemId
            if (itemId.isBlank()) continue
            seen += itemId
            val payload = SyncPayloads.customDrinkPayload(preset, unitDao.getUnitsForDrink(preset.id))
            val hash = payloadHash(payload)
            val meta = metas[itemId]
            val version = when {
                meta == null -> bump(null, nowMillis, deviceId).also {
                    upsertMeta(SyncCollections.CUSTOM_DRINK, itemId, it, deleted = false, hash)
                }
                meta.deleted -> bump(meta.version(), nowMillis, deviceId).also {
                    upsertMeta(SyncCollections.CUSTOM_DRINK, itemId, it, deleted = false, hash)
                }
                meta.contentHash != hash -> bump(meta.version(), nowMillis, deviceId).also {
                    upsertMeta(SyncCollections.CUSTOM_DRINK, itemId, it, deleted = false, hash)
                }
                else -> meta.version()
            }
            records += SyncRecord(SyncCollections.CUSTOM_DRINK, itemId, version, deleted = false, payload)
        }
        for (meta in metas.values) {
            if (meta.recordId in seen) continue
            if (meta.deleted) {
                records += SyncRecord(
                    SyncCollections.CUSTOM_DRINK, meta.recordId, meta.version(), deleted = true, payload = null
                )
            } else {
                val version = bump(meta.version(), nowMillis, deviceId)
                upsertMeta(SyncCollections.CUSTOM_DRINK, meta.recordId, version, deleted = true, hash = "")
                records += SyncRecord(
                    SyncCollections.CUSTOM_DRINK, meta.recordId, version, deleted = true, payload = null
                )
            }
        }
        return records
    }

    /**
     * Returns null when there is no local settings change to upload: a device that has never
     * synced settings and still holds its factory defaults must bootstrap from the
     * authoritative remote snapshot instead of pushing defaults whose fresh version would
     * overwrite it (issue #3). The apply path treats a null local record as "no local
     * change", so an existing remote settings record is applied to the device. The baseline
     * is the payload a fresh empty-preferences device maps to at detection time
     * ([SyncPayloads.freshDefaultPayloadHash]), so a locale change before the first sync
     * cannot diverge the comparison.
     */
    private suspend fun detectSettingsChange(nowMillis: Long, deviceId: String): SyncRecord? {
        val current = settingsRepo.settingsFlow.first()
        val payload = SyncPayloads.settingsPayload(current)
        val hash = payloadHash(payload)
        // Computed back-to-back with the current read, before any further suspending call,
        // so both locale-sensitive mappings evaluate the same default locale; deriving the
        // baseline from raw defaultSettings would freeze dateFormat at repository creation
        // while fromStorage(null) re-evaluates the current locale on every read.
        val defaultHash = SyncPayloads.freshDefaultPayloadHash(settingsRepo.defaultSettings)
        val meta = metaDao.get(SyncCollections.SETTINGS, SyncPayloads.SETTINGS_RECORD_ID)
        if (isUntouchedLocalDefaults(meta != null, hash, defaultHash)) return null
        val version = when {
            meta == null || meta.deleted || meta.contentHash != hash ->
                bump(meta?.version(), nowMillis, deviceId).also {
                    upsertMeta(SyncCollections.SETTINGS, SyncPayloads.SETTINGS_RECORD_ID, it, deleted = false, hash)
                }
            else -> meta.version()
        }
        return SyncRecord(
            SyncCollections.SETTINGS, SyncPayloads.SETTINGS_RECORD_ID, version, deleted = false, payload
        )
    }

    /**
     * Applies the authoritative post-merge snapshot from the server. Room data is re-detected
     * and merged inside a single transaction; settings live in DataStore and are merged right
     * after, with their own fresh re-detection. At an exact version tie the remote record is
     * applied too: the server keeps its first-stored value on ties and returns it as
     * authoritative, so applying it is what converges both sides.
     */
    private suspend fun applyAuthoritative(remoteRecords: List<SyncRecord>, nowMillis: Long, deviceId: String) {
        val remoteByKey = remoteRecords.associateBy { it.key }
        db.withTransaction {
            // Re-detect first: local edits made during the network call get a fresh, higher
            // version here and therefore win (or lose) by the same deterministic rule.
            val localNow = buildList {
                addAll(detectConsumptionChanges(nowMillis, deviceId))
                addAll(detectCustomDrinkChanges(nowMillis, deviceId))
            }
            val localByKey = localNow.associateBy { it.key }
            val keys = (localByKey.keys + remoteByKey.keys)
                .filter { it.first != SyncCollections.SETTINGS }
                // Custom drinks first so consumption entries can reference them.
                .sortedBy { if (it.first == SyncCollections.CUSTOM_DRINK) 0 else 1 }
            for (key in keys) {
                val local = localByKey[key]
                val remote = remoteByKey[key]
                if (remote != null && shouldApplyRemote(local, remote)) applyRemoteRecord(remote)
            }
        }
        applyRemoteSettingsIfNeeded(remoteByKey, nowMillis, deviceId)
    }

    private suspend fun applyRemoteRecord(remote: SyncRecord) {
        when (remote.collection) {
            SyncCollections.CONSUMPTION -> applyRemoteConsumption(remote)
            SyncCollections.CUSTOM_DRINK -> applyRemoteCustomDrink(remote)
        }
    }

    private suspend fun applyRemoteConsumption(remote: SyncRecord) {
        if (remote.deleted) {
            logDao.deleteManualEntryBySyncUuid(remote.recordId)
            upsertMeta(SyncCollections.CONSUMPTION, remote.recordId, remote.version, deleted = true, hash = "")
            return
        }
        val payload = remote.payload
            ?: throw SyncException(SyncError.INVALID_RESPONSE, detail = "Live record without payload")
        val parsed = SyncPayloads.parseConsumptionPayload(payload, remote.recordId)
        val existing = logDao.getEntryBySyncUuid(remote.recordId)
        if (existing == null) {
            logDao.logDrink(parsed)
        } else {
            logDao.updateEntry(parsed.copy(id = existing.id))
        }
        // Hash the state as actually written so the next snapshot sees no local change.
        val written = logDao.getEntryBySyncUuid(remote.recordId)
        val hash = payloadHash(written?.let { SyncPayloads.consumptionPayload(it) })
        upsertMeta(SyncCollections.CONSUMPTION, remote.recordId, remote.version, deleted = false, hash)
    }

    private suspend fun applyRemoteCustomDrink(remote: SyncRecord) {
        if (remote.deleted) {
            val existing = presetDao.getCustomPresetByItemId(remote.recordId)
            if (existing != null) {
                unitDao.deleteUnitsForDrink(existing.id)
                presetDao.deleteCustomPreset(existing.id)
            }
            upsertMeta(SyncCollections.CUSTOM_DRINK, remote.recordId, remote.version, deleted = true, hash = "")
            return
        }
        val payload = remote.payload
            ?: throw SyncException(SyncError.INVALID_RESPONSE, detail = "Live record without payload")
        val parsed = SyncPayloads.parseCustomDrinkPayload(payload)
        if (parsed.preset.itemId != remote.recordId) {
            throw SyncException(SyncError.INVALID_RESPONSE, detail = "customDrink recordId/itemId mismatch")
        }
        val existing = presetDao.getCustomPresetByItemId(remote.recordId)
        val drinkId = if (existing == null) {
            // Never let a remote custom drink take over a bundled catalog itemId.
            val catalog = presetDao.getPresetByItemId(remote.recordId)
            if (catalog != null) {
                throw SyncException(SyncError.INVALID_RESPONSE, detail = "customDrink collides with catalog itemId")
            }
            presetDao.insertAndGetId(parsed.preset).toInt()
        } else {
            presetDao.update(parsed.preset.copy(id = existing.id))
            unitDao.deleteUnitsForDrink(existing.id)
            existing.id
        }
        for (unit in parsed.units) unitDao.insert(unit.copy(drinkId = drinkId))
        val written = presetDao.getCustomPresetByItemId(remote.recordId)
        val hash = payloadHash(
            written?.let { SyncPayloads.customDrinkPayload(it, unitDao.getUnitsForDrink(it.id)) }
        )
        upsertMeta(SyncCollections.CUSTOM_DRINK, remote.recordId, remote.version, deleted = false, hash)
    }

    private suspend fun applyRemoteSettingsIfNeeded(
        remoteByKey: Map<Pair<String, String>, SyncRecord>,
        nowMillis: Long,
        deviceId: String,
    ) {
        val key = SyncCollections.SETTINGS to SyncPayloads.SETTINGS_RECORD_ID
        val remote = remoteByKey[key] ?: return
        // Fresh re-detection catches settings edits made during the network call. A null
        // local record is a fresh device with untouched defaults (issue #3): it has no local
        // change to assert, so shouldApplyRemote lets the remote snapshot bootstrap it.
        val local = detectSettingsChange(nowMillis, deviceId)
        // Exact tie: apply the remote value as well — the server's stored value is
        // authoritative on ties and this is what converges both sides.
        if (!shouldApplyRemote(local, remote)) return
        if (remote.deleted) {
            // Settings always exist on a device; a remote tombstone must never wipe them.
            // Re-assert the local settings with a strictly higher version instead.
            val bumped = bump(remote.version, nowMillis, deviceId)
            val current = settingsRepo.settingsFlow.first()
            val hash = payloadHash(SyncPayloads.settingsPayload(current))
            upsertMeta(SyncCollections.SETTINGS, SyncPayloads.SETTINGS_RECORD_ID, bumped, deleted = false, hash)
            return
        }
        val payload = remote.payload
            ?: throw SyncException(SyncError.INVALID_RESPONSE, detail = "Live record without payload")
        val parsed = SyncPayloads.parseSettingsPayload(payload)
        // Only syncable keys are written; device-local state (Health Connect, automation,
        // onboarding, notifications) keeps its current local values.
        settingsRepo.applySyncedSettings(parsed)
        val current = settingsRepo.settingsFlow.first()
        val hash = payloadHash(SyncPayloads.settingsPayload(current))
        upsertMeta(SyncCollections.SETTINGS, SyncPayloads.SETTINGS_RECORD_ID, remote.version, deleted = false, hash)
    }

    private fun SyncMeta.version() = SyncVersion(updatedAtMillis, revision, deviceId, changeId)

    private fun bump(previous: SyncVersion?, nowMillis: Long, deviceId: String): SyncVersion =
        nextVersion(previous, nowMillis, deviceId, java.util.UUID.randomUUID().toString())

    private suspend fun upsertMeta(
        collection: String,
        recordId: String,
        version: SyncVersion,
        deleted: Boolean,
        hash: String,
    ) {
        metaDao.upsert(
            SyncMeta(
                collection = collection,
                recordId = recordId,
                updatedAtMillis = version.updatedAtMillis,
                revision = version.revision,
                deviceId = version.deviceId,
                changeId = version.changeId,
                deleted = deleted,
                contentHash = hash,
            )
        )
    }

    companion object {
        // Shared across engine instances (ViewModel, Worker) so manual and periodic syncs
        // can never run concurrently.
        private val syncMutex = Mutex()

        fun create(context: Context): SyncEngine {
            val appContext = context.applicationContext
            return SyncEngine(
                appContext = appContext,
                db = CaffeineDatabase.getDatabase(appContext),
                settingsRepo = SettingsRepository(appContext),
                config = SyncConfigStore(appContext),
                tokens = SyncTokenStore(appContext),
            )
        }
    }
}
