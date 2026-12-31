package com.uc.caffeine.sync

import org.json.JSONObject
import java.security.MessageDigest

/**
 * Wire model of one synced record, shared with the server contract:
 * per (collection, recordId) the lexicographically higher version tuple
 * (updatedAtMillis, revision, deviceId, changeId) wins. Tombstones (deleted=true,
 * payload=null) are records too and stay in the snapshot forever.
 */
data class SyncVersion(
    val updatedAtMillis: Long,
    val revision: Long,
    val deviceId: String,
    val changeId: String,
) : Comparable<SyncVersion> {
    override fun compareTo(other: SyncVersion): Int =
        compareValuesBy(this, other,
            { it.updatedAtMillis }, { it.revision }, { it.deviceId }, { it.changeId })
}

data class SyncRecord(
    val collection: String,
    val recordId: String,
    val version: SyncVersion,
    val deleted: Boolean,
    /** Null when [deleted] is true. */
    val payload: JSONObject?,
) {
    val key: Pair<String, String> get() = collection to recordId
}

/**
 * Deterministic conflict rule, identical on client and server: the higher version
 * tuple wins; on an exact tie (same tuple, hence same changeId) the existing value
 * stays authoritative — the server's response then converges both sides.
 */
fun resolveConflict(existing: SyncRecord, incoming: SyncRecord): SyncRecord {
    require(existing.key == incoming.key) { "Cannot merge different records: ${existing.key} vs ${incoming.key}" }
    return if (incoming.version > existing.version) incoming else existing
}

/**
 * Apply-path decision for the authoritative response: the remote record is applied when it
 * is strictly newer OR at an exact version tie. On a tie the server keeps its first-stored
 * value and returns it as authoritative, so applying the remote record (even with a
 * deviating payload) is what converges both sides. Generic [resolveConflict] intentionally
 * keeps the existing value on ties; this decision is the apply-side counterpart.
 */
fun shouldApplyRemote(local: SyncRecord?, remote: SyncRecord?): Boolean = when {
    remote == null -> false
    local == null -> true
    else -> remote.version >= local.version
}

/**
 * First-sync bootstrap rule for the settings singleton (issue #3). A device that has never
 * synced settings (no meta row) whose current payload still equals its factory defaults has
 * no local change to assert: uploading those defaults with a fresh version would let them
 * win the version comparison and overwrite the authoritative remote snapshot. When this
 * returns true the engine uploads no settings record, and the apply path — which treats a
 * null local record as "no local change" — bootstraps the device from the remote snapshot
 * instead. A payload differing from the defaults is a genuine pre-first-sync edit and keeps
 * the normal bump-and-upload conflict behavior; once a meta row exists the device always
 * participates in the normal conflict rule, whatever the values.
 */
fun isUntouchedLocalDefaults(hasMeta: Boolean, contentHash: String, defaultContentHash: String): Boolean =
    !hasMeta && contentHash == defaultContentHash

/** Next local version: strictly above [previous] so a change always wins over what it replaces. */
fun nextVersion(previous: SyncVersion?, nowMillis: Long, deviceId: String, changeId: String): SyncVersion {
    val updatedAt = maxOf(nowMillis, (previous?.updatedAtMillis ?: 0L) + 1L)
    val revision = (previous?.revision ?: 0L) + 1L
    return SyncVersion(updatedAt, revision, deviceId, changeId)
}

fun SyncRecord.toWireJson(): JSONObject = JSONObject().apply {
    put("collection", collection)
    put("recordId", recordId)
    put("updatedAtMillis", version.updatedAtMillis)
    put("revision", version.revision)
    put("deviceId", version.deviceId)
    put("changeId", version.changeId)
    put("deleted", deleted)
    put("payload", if (deleted || payload == null) JSONObject.NULL else payload)
}

/**
 * Parses one wire record. Unknown (future) collections return null so they can be skipped;
 * known collections with missing/malformed required fields throw
 * [SyncException(INVALID_RESPONSE)] — a partial snapshot must never count as success.
 */
fun JSONObject.toSyncRecord(): SyncRecord? {
    val collection = optString("collection")
    if (collection.isEmpty()) throw SyncException(SyncError.INVALID_RESPONSE, detail = "Record without collection")
    if (collection !in SyncCollections.ALL) return null
    val recordId = optString("recordId")
    if (recordId.isEmpty()) throw SyncException(SyncError.INVALID_RESPONSE, detail = "Record without recordId")
    if (!has("deleted")) throw SyncException(SyncError.INVALID_RESPONSE, detail = "Record without deleted flag")
    val deleted = try {
        getBoolean("deleted")
    } catch (e: Exception) {
        throw SyncException(SyncError.INVALID_RESPONSE, detail = "Malformed deleted flag")
    }
    val payload = optJSONObject("payload")
    if (deleted && payload != null) {
        throw SyncException(SyncError.INVALID_RESPONSE, detail = "Tombstone carrying a payload")
    }
    if (!deleted && payload == null) {
        throw SyncException(SyncError.INVALID_RESPONSE, detail = "Live record without payload")
    }
    val updatedAtMillis = strictLong("updatedAtMillis")
    val revision = strictLong("revision")
    if (updatedAtMillis < 0 || revision < 0) {
        throw SyncException(SyncError.INVALID_RESPONSE, detail = "Negative version values")
    }
    val deviceId = strictString("deviceId")
    val changeId = strictString("changeId")
    if (deviceId.isEmpty() || changeId.isEmpty()) {
        throw SyncException(SyncError.INVALID_RESPONSE, detail = "Empty deviceId/changeId")
    }
    return SyncRecord(
        collection = collection,
        recordId = recordId,
        version = SyncVersion(updatedAtMillis, revision, deviceId, changeId),
        deleted = deleted,
        payload = if (deleted) null else payload,
    )
}

private fun JSONObject.strictLong(key: String): Long = try {
    getLong(key)
} catch (e: Exception) {
    throw SyncException(SyncError.INVALID_RESPONSE, detail = "Missing/malformed $key")
}

private fun JSONObject.strictString(key: String): String = try {
    getString(key)
} catch (e: Exception) {
    throw SyncException(SyncError.INVALID_RESPONSE, detail = "Missing/malformed $key")
}

object SyncCollections {
    const val CONSUMPTION = "consumption"
    const val CUSTOM_DRINK = "customDrink"
    const val SETTINGS = "settings"
    val ALL = setOf(CONSUMPTION, CUSTOM_DRINK, SETTINGS)
}

/**
 * Canonical JSON for hashing: object keys sorted recursively, integral doubles rendered
 * without a fraction so `1`, `1.0` and a Python re-serialized `1.0` all hash identically.
 * Array order is significant (mappers emit deterministic order).
 */
fun canonicalJson(value: Any?): String = when (value) {
    null, JSONObject.NULL -> "null"
    is JSONObject -> {
        val keys = value.keys().asSequence().toList().sorted()
        keys.joinToString(",", "{", "}") { key ->
            JSONObject.quote(key) + ":" + canonicalJson(value.opt(key))
        }
    }
    is org.json.JSONArray -> {
        (0 until value.length()).joinToString(",", "[", "]") { canonicalJson(value.opt(it)) }
    }
    is Boolean, is Int, is Long -> value.toString()
    is Double -> {
        if (value.isFinite() && value == Math.rint(value) && Math.abs(value) < 1e15) {
            value.toLong().toString()
        } else {
            value.toString()
        }
    }
    is Float -> canonicalJson(value.toDouble())
    is Number -> value.toString()
    else -> JSONObject.quote(value.toString())
}

/** SHA-256 over the canonical payload form; "" for tombstones. */
fun payloadHash(payload: JSONObject?): String {
    if (payload == null) return ""
    val digest = MessageDigest.getInstance("SHA-256")
    val bytes = digest.digest(canonicalJson(payload).toByteArray(Charsets.UTF_8))
    return bytes.joinToString("") { "%02x".format(it) }
}
