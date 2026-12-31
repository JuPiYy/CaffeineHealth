package com.uc.caffeine.sync

import com.uc.caffeine.data.model.ConsumptionEntry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Snapshot-merge behaviour of the apply path: which side wins, tie handling, tombstones,
 * and cross-device convergence for legacy (pre-sync) data.
 */
class SyncMergeTest {

    private fun record(
        collection: String = SyncCollections.CONSUMPTION,
        recordId: String = "rec-1",
        updatedAt: Long,
        revision: Long = 1,
        deviceId: String = "device-a",
        changeId: String = "change-1",
        deleted: Boolean = false,
        payload: JSONObject? = if (deleted) null else JSONObject().put("v", 1),
    ) = SyncRecord(collection, recordId, SyncVersion(updatedAt, revision, deviceId, changeId), deleted, payload)

    // ---- Apply decision (shouldApplyRemote) ----

    @Test
    fun remoteStrictlyNewerIsApplied() {
        val local = record(updatedAt = 1_000)
        val remote = record(updatedAt = 2_000, deviceId = "device-b")
        assertTrue(shouldApplyRemote(local, remote))
    }

    @Test
    fun remoteStrictlyOlderIsNotApplied() {
        val local = record(updatedAt = 2_000)
        val remote = record(updatedAt = 1_000, deviceId = "device-b")
        assertFalse(shouldApplyRemote(local, remote))
    }

    @Test
    fun exactVersionTieAppliesRemoteEvenWithDeviatingPayload() {
        // The server keeps its first-stored value on an exact tie and returns it as
        // authoritative; the client must apply it or the two sides never converge.
        val local = record(updatedAt = 1_000, payload = JSONObject().put("v", "local"))
        val remote = record(updatedAt = 1_000, payload = JSONObject().put("v", "server"))
        assertEquals(local.version, remote.version)
        assertTrue(shouldApplyRemote(local, remote))
    }

    @Test
    fun remoteOnlyRecordIsApplied() {
        assertTrue(shouldApplyRemote(null, record(updatedAt = 1_000)))
    }

    @Test
    fun localOnlyRecordIsNotApplied() {
        assertFalse(shouldApplyRemote(record(updatedAt = 1_000), null))
    }

    @Test
    fun newerRemoteTombstoneIsApplied() {
        val local = record(updatedAt = 1_000, deleted = false)
        val remote = record(updatedAt = 2_000, deleted = true)
        assertTrue(shouldApplyRemote(local, remote))
    }

    @Test
    fun newerLocalTombstoneBeatsOlderRemoteLiveRecord() {
        val local = record(updatedAt = 2_000, deleted = true)
        val remote = record(updatedAt = 1_000, deleted = false)
        assertFalse(shouldApplyRemote(local, remote))
    }

    // ---- Convergence simulation ----

    /** Server-side merge per the contract: higher tuple wins; exact tie keeps first-stored. */
    private fun serverMerge(stored: MutableMap<Pair<String, String>, SyncRecord>, incoming: List<SyncRecord>) {
        for (record in incoming) {
            val current = stored[record.key]
            if (current == null || record.version > current.version) {
                stored[record.key] = record
            }
        }
    }

    /** Client-side apply of the authoritative response. */
    private fun clientApply(local: MutableMap<Pair<String, String>, SyncRecord>, authoritative: List<SyncRecord>) {
        for (remote in authoritative) {
            if (shouldApplyRemote(local[remote.key], remote)) {
                local[remote.key] = remote
            }
        }
    }

    @Test
    fun twoDevicesConvergeAfterSecondSyncRound() {
        // Both devices hold the same record with different versions (concurrent edits).
        val deviceA = mutableMapOf<Pair<String, String>, SyncRecord>(
            ("consumption" to "rec-1") to record(updatedAt = 5_000, deviceId = "device-a", changeId = "ca")
        )
        val deviceB = mutableMapOf<Pair<String, String>, SyncRecord>(
            ("consumption" to "rec-1") to record(updatedAt = 6_000, deviceId = "device-b", changeId = "cb")
        )
        val server = mutableMapOf<Pair<String, String>, SyncRecord>()

        // Round 1: A pushes, then B pushes; server keeps B's newer version.
        serverMerge(server, deviceA.values.toList())
        serverMerge(server, deviceB.values.toList())
        clientApply(deviceA, server.values.toList())
        clientApply(deviceB, server.values.toList())
        // A applied B's newer record; B kept its own at the tie... B's record IS the server's.
        assertEquals(server.getValue("consumption" to "rec-1").version, deviceA.getValue("consumption" to "rec-1").version)
        assertEquals(server.getValue("consumption" to "rec-1").version, deviceB.getValue("consumption" to "rec-1").version)

        // Round 2: both push again; nothing changes anywhere — converged.
        serverMerge(server, deviceA.values.toList())
        serverMerge(server, deviceB.values.toList())
        clientApply(deviceA, server.values.toList())
        clientApply(deviceB, server.values.toList())
        assertEquals(deviceA, deviceB)
        assertEquals(server, deviceA)
    }

    @Test
    fun legacyRowsFromSameOldBackupConvergeToOneRecord() {
        // Two devices restore the same pre-sync backup: rows have no syncUuid, so both
        // derive the same deterministic fingerprint id and merge instead of duplicating.
        val oldRow = ConsumptionEntry(
            drinkName = "Drip Coffee",
            caffeineMg = 95,
            emoji = "☕",
            presetItemId = "drip-coffee",
            quantity = 1.0,
            unitKey = "cup",
            unitCaffeineMg = 95.0,
            imageName = "",
            absorptionRate = 45,
            startedAtMillis = 1_700_000_000_000L,
            durationMinutes = 10,
            healthConnectRecordId = null,
            syncUuid = null,
        )
        val recordIdA = SyncPayloads.legacyConsumptionRecordId(oldRow)
        val recordIdB = SyncPayloads.legacyConsumptionRecordId(oldRow.copy(id = 77))
        assertEquals(recordIdA, recordIdB)

        val key = SyncCollections.CONSUMPTION to recordIdA
        val deviceA = mutableMapOf(key to record(recordId = recordIdA, updatedAt = 5_000, deviceId = "device-a", changeId = "ca", payload = SyncPayloads.consumptionPayload(oldRow)))
        val deviceB = mutableMapOf(key to record(recordId = recordIdB, updatedAt = 6_000, deviceId = "device-b", changeId = "cb", payload = SyncPayloads.consumptionPayload(oldRow)))
        val server = mutableMapOf<Pair<String, String>, SyncRecord>()

        serverMerge(server, deviceA.values.toList())
        serverMerge(server, deviceB.values.toList())
        clientApply(deviceA, server.values.toList())
        clientApply(deviceB, server.values.toList())

        // Exactly ONE record exists everywhere — no duplicate from the same old history.
        assertEquals(1, server.size)
        assertEquals(1, deviceA.size)
        assertEquals(1, deviceB.size)
        assertEquals(deviceA, deviceB)
    }

    @Test
    fun distinctLegacyRowsKeepDistinctIdentities() {
        val row1 = ConsumptionEntry(drinkName = "Coffee", caffeineMg = 95, emoji = "☕", startedAtMillis = 1_000L, syncUuid = null)
        val row2 = ConsumptionEntry(drinkName = "Tea", caffeineMg = 48, emoji = "🍵", startedAtMillis = 2_000L, syncUuid = null)
        assertTrue(SyncPayloads.legacyConsumptionRecordId(row1) != SyncPayloads.legacyConsumptionRecordId(row2))
    }
}
