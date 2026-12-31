package com.uc.caffeine.sync

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Conflict rule: per (collection, recordId) the lexicographically higher tuple
 * (updatedAtMillis, revision, deviceId, changeId) wins; exact ties keep the existing value.
 */
class SyncConflictTest {

    private fun record(
        updatedAt: Long,
        revision: Long,
        deviceId: String = "device-a",
        changeId: String = "change-1",
        deleted: Boolean = false,
        payload: JSONObject? = if (deleted) null else JSONObject().put("x", 1),
    ) = SyncRecord(
        collection = SyncCollections.CONSUMPTION,
        recordId = "rec-1",
        version = SyncVersion(updatedAt, revision, deviceId, changeId),
        deleted = deleted,
        payload = payload,
    )

    @Test
    fun newerUpdatedAtWins() {
        val older = record(updatedAt = 1_000, revision = 1)
        val newer = record(updatedAt = 2_000, revision = 1)
        assertEquals(newer, resolveConflict(older, newer))
        assertEquals(newer, resolveConflict(newer, older))
    }

    @Test
    fun higherRevisionBreaksUpdatedAtTie() {
        val lower = record(updatedAt = 1_000, revision = 1)
        val higher = record(updatedAt = 1_000, revision = 2)
        assertEquals(higher, resolveConflict(lower, higher))
        assertEquals(higher, resolveConflict(higher, lower))
    }

    @Test
    fun higherDeviceIdBreaksRevisionTie() {
        val a = record(updatedAt = 1_000, revision = 1, deviceId = "device-a", changeId = "same")
        val b = record(updatedAt = 1_000, revision = 1, deviceId = "device-b", changeId = "same")
        assertEquals(b, resolveConflict(a, b))
        assertEquals(b, resolveConflict(b, a))
    }

    @Test
    fun higherChangeIdBreaksDeviceTie() {
        val a = record(updatedAt = 1_000, revision = 1, deviceId = "device-a", changeId = "change-1")
        val b = record(updatedAt = 1_000, revision = 1, deviceId = "device-a", changeId = "change-2")
        assertEquals(b, resolveConflict(a, b))
        assertEquals(b, resolveConflict(b, a))
    }

    @Test
    fun exactTieKeepsExistingValue() {
        val existing = record(updatedAt = 1_000, revision = 1, payload = JSONObject().put("x", 1))
        val incoming = record(updatedAt = 1_000, revision = 1, payload = JSONObject().put("x", 2))
        // On an exact tie the first argument (the existing value) wins, whichever side it is.
        assertSame(existing, resolveConflict(existing, incoming))
        assertSame(incoming, resolveConflict(incoming, existing))
    }

    @Test
    fun newerTombstoneBeatsOlderLiveRecord() {
        val live = record(updatedAt = 1_000, revision = 1, deleted = false)
        val tombstone = record(updatedAt = 2_000, revision = 2, deleted = true)
        assertEquals(tombstone, resolveConflict(live, tombstone))
    }

    @Test
    fun newerLiveRecordBeatsOlderTombstone() {
        val tombstone = record(updatedAt = 1_000, revision = 1, deleted = true)
        val live = record(updatedAt = 2_000, revision = 2, deleted = false)
        assertEquals(live, resolveConflict(tombstone, live))
    }

    @Test
    fun olderTombstoneLosesToNewerLiveRecord() {
        val tombstone = record(updatedAt = 1_000, revision = 5, deleted = true)
        val live = record(updatedAt = 2_000, revision = 1, deleted = false)
        assertEquals(live, resolveConflict(tombstone, live))
    }

    @Test
    fun nextVersionIsStrictlyGreaterEvenWithBackwardClock() {
        val previous = SyncVersion(updatedAtMillis = 5_000, revision = 3, deviceId = "d", changeId = "c")
        val next = nextVersion(previous, nowMillis = 1_000, deviceId = "d", changeId = "c2")
        assertTrue(next > previous)
        assertEquals(5_001L, next.updatedAtMillis)
        assertEquals(4L, next.revision)
    }

    @Test
    fun nextVersionStartsAtOneForNewRecords() {
        val first = nextVersion(null, nowMillis = 1_000, deviceId = "d", changeId = "c")
        assertEquals(1_000L, first.updatedAtMillis)
        assertEquals(1L, first.revision)
    }
}
