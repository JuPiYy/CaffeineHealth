package com.uc.caffeine.sync

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

/**
 * Wire-format validation: known collections with malformed required fields must raise
 * INVALID_RESPONSE (a partial snapshot must never count as success); unknown future
 * collections are skipped.
 */
class SyncWireValidationTest {

    private fun validRecordJson() = JSONObject()
        .put("collection", "consumption")
        .put("recordId", "rec-1")
        .put("updatedAtMillis", 1_000L)
        .put("revision", 1L)
        .put("deviceId", "device-a")
        .put("changeId", "change-1")
        .put("deleted", false)
        .put("payload", JSONObject().put("drinkName", "Coffee"))

    private fun expectInvalid(json: JSONObject) {
        try {
            json.toSyncRecord()
            fail("Expected SyncException for $json")
        } catch (e: SyncException) {
            assertEquals(SyncError.INVALID_RESPONSE, e.kind)
        }
    }

    @Test
    fun validRecordParses() {
        val record = validRecordJson().toSyncRecord()!!
        assertEquals("consumption", record.collection)
        assertEquals("rec-1", record.recordId)
        assertEquals(SyncVersion(1_000L, 1L, "device-a", "change-1"), record.version)
        assertEquals(false, record.deleted)
        assertEquals("Coffee", record.payload!!.getString("drinkName"))
    }

    @Test
    fun wireRoundTripPreservesRecord() {
        val original = validRecordJson().toSyncRecord()!!
        val parsed = original.toWireJson().toSyncRecord()!!
        assertEquals(original.collection, parsed.collection)
        assertEquals(original.recordId, parsed.recordId)
        assertEquals(original.version, parsed.version)
        assertEquals(original.deleted, parsed.deleted)
        assertEquals(canonicalJson(original.payload), canonicalJson(parsed.payload))
    }

    @Test
    fun tombstoneWireRoundTrip() {
        val tombstone = SyncRecord(
            collection = SyncCollections.CONSUMPTION,
            recordId = "rec-1",
            version = SyncVersion(1_000L, 2L, "device-a", "change-2"),
            deleted = true,
            payload = null,
        )
        val parsed = tombstone.toWireJson().toSyncRecord()!!
        assertEquals(tombstone, parsed)
        assertNull(parsed.payload)
    }

    @Test
    fun unknownFutureCollectionIsSkipped() {
        val json = validRecordJson().put("collection", "futureCollection")
        assertNull(json.toSyncRecord())
    }

    @Test
    fun missingCollectionThrows() {
        val json = validRecordJson()
        json.remove("collection")
        expectInvalid(json)
    }

    @Test
    fun emptyRecordIdThrows() {
        expectInvalid(validRecordJson().put("recordId", ""))
    }

    @Test
    fun missingDeletedFlagThrows() {
        val json = validRecordJson()
        json.remove("deleted")
        expectInvalid(json)
    }

    @Test
    fun tombstoneCarryingPayloadThrows() {
        expectInvalid(validRecordJson().put("deleted", true))
    }

    @Test
    fun liveRecordWithoutPayloadThrows() {
        expectInvalid(validRecordJson().put("payload", JSONObject.NULL))
    }

    @Test
    fun emptyDeviceIdThrows() {
        expectInvalid(validRecordJson().put("deviceId", ""))
    }

    @Test
    fun emptyChangeIdThrows() {
        expectInvalid(validRecordJson().put("changeId", ""))
    }

    @Test
    fun negativeVersionValuesThrow() {
        expectInvalid(validRecordJson().put("updatedAtMillis", -1L))
        expectInvalid(validRecordJson().put("revision", -5L))
    }

    @Test
    fun malformedVersionTypeThrows() {
        expectInvalid(validRecordJson().put("updatedAtMillis", JSONObject.NULL))
        expectInvalid(validRecordJson().put("revision", "abc"))
    }
}
