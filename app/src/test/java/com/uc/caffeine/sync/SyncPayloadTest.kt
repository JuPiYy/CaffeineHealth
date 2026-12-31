package com.uc.caffeine.sync

import com.uc.caffeine.data.HcSleepMode
import com.uc.caffeine.data.MAX_RECENT_SERVINGS
import com.uc.caffeine.data.NewFeature
import com.uc.caffeine.data.ProfileFactors
import com.uc.caffeine.data.UserSettings
import com.uc.caffeine.data.model.ConsumptionEntry
import com.uc.caffeine.data.model.DrinkPreset
import com.uc.caffeine.data.model.DrinkUnit
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalTime

/** Payload mapping between app models and the wire JSON, incl. hashing stability. */
class SyncPayloadTest {

    private fun sampleEntry(syncUuid: String? = "uuid-1") = ConsumptionEntry(
        id = 42,
        drinkName = "Flat White",
        caffeineMg = 130,
        emoji = "☕",
        presetItemId = "custom-abc",
        quantity = 1.5,
        unitKey = "cup",
        unitCaffeineMg = 86.5,
        imageName = "flat_white.png",
        absorptionRate = 45,
        startedAtMillis = 1_700_000_000_000L,
        durationMinutes = 15,
        healthConnectRecordId = null,
        syncUuid = syncUuid,
    )

    @Test
    fun consumptionPayloadRoundTripPreservesAllSyncedFields() {
        val entry = sampleEntry()
        val payload = SyncPayloads.consumptionPayload(entry)
        // Local-only fields never enter the payload.
        assertFalse(payload.has("id"))
        assertFalse(payload.has("healthConnectRecordId"))
        assertFalse(payload.has("syncUuid"))

        val parsed = SyncPayloads.parseConsumptionPayload(payload, "uuid-1")
        assertEquals(entry.drinkName, parsed.drinkName)
        assertEquals(entry.caffeineMg, parsed.caffeineMg)
        assertEquals(entry.emoji, parsed.emoji)
        assertEquals(entry.presetItemId, parsed.presetItemId)
        assertEquals(entry.quantity, parsed.quantity, 0.0001)
        assertEquals(entry.unitKey, parsed.unitKey)
        assertEquals(entry.unitCaffeineMg, parsed.unitCaffeineMg, 0.0001)
        assertEquals(entry.imageName, parsed.imageName)
        assertEquals(entry.absorptionRate, parsed.absorptionRate)
        assertEquals(entry.startedAtMillis, parsed.startedAtMillis)
        assertEquals(entry.durationMinutes, parsed.durationMinutes)
        assertNull(parsed.healthConnectRecordId)
        assertEquals("uuid-1", parsed.syncUuid)
        assertEquals(0, parsed.id)
    }

    @Test
    fun consumptionPayloadHashIsStableAcrossRoundTrip() {
        // Critical for convergence: a record applied from a remote snapshot must hash
        // identically when re-mapped from the written row, or it would be re-detected
        // as a new local change forever.
        val entry = sampleEntry()
        val hashBefore = payloadHash(SyncPayloads.consumptionPayload(entry))
        val parsed = SyncPayloads.parseConsumptionPayload(SyncPayloads.consumptionPayload(entry), "uuid-1")
        val hashAfter = payloadHash(SyncPayloads.consumptionPayload(parsed))
        assertEquals(hashBefore, hashAfter)
    }

    @Test
    fun consumptionParseThrowsOnMissingRequiredFields() {
        val payload = SyncPayloads.consumptionPayload(sampleEntry())
        payload.remove("drinkName")
        try {
            SyncPayloads.parseConsumptionPayload(payload, "uuid-1")
            fail("Expected SyncException")
        } catch (e: SyncException) {
            assertEquals(SyncError.INVALID_RESPONSE, e.kind)
        }
    }

    @Test
    fun remotePayloadCanNeverCreateHealthConnectImport() {
        // Even a hand-crafted payload cannot turn a synced record into an HC import:
        // the parser hard-codes healthConnectRecordId = null.
        val payload = SyncPayloads.consumptionPayload(sampleEntry())
        payload.put("healthConnectRecordId", "hc-foreign")
        val parsed = SyncPayloads.parseConsumptionPayload(payload, "uuid-1")
        assertNull(parsed.healthConnectRecordId)
    }

    @Test
    fun newEntriesGetRandomUuidButLegacyRowsCanBeNull() {
        val fresh = ConsumptionEntry(drinkName = "A", caffeineMg = 1, emoji = "☕")
        val other = ConsumptionEntry(drinkName = "A", caffeineMg = 1, emoji = "☕")
        assertTrue(fresh.syncUuid?.isNotEmpty() == true)
        assertTrue(fresh.syncUuid != other.syncUuid)
        val legacy = ConsumptionEntry(drinkName = "A", caffeineMg = 1, emoji = "☕", syncUuid = null)
        assertNull(legacy.syncUuid)
    }

    @Test
    fun legacyFingerprintIsDeterministicForIdenticalRows() {
        // The same old backup row restored on two devices must map to the same record id.
        val deviceA = sampleEntry(syncUuid = null)
        val deviceB = sampleEntry(syncUuid = null).copy(id = 99)
        val idA = SyncPayloads.legacyConsumptionRecordId(deviceA)
        val idB = SyncPayloads.legacyConsumptionRecordId(deviceB)
        assertEquals(idA, idB)
        assertTrue(idA.startsWith(SyncPayloads.LEGACY_ID_PREFIX))
    }

    @Test
    fun legacyFingerprintDiffersForDifferentContent() {
        val a = SyncPayloads.legacyConsumptionRecordId(sampleEntry(syncUuid = null))
        val b = SyncPayloads.legacyConsumptionRecordId(sampleEntry(syncUuid = null).copy(caffeineMg = 131))
        assertTrue(a != b)
    }

    @Test
    fun customDrinkPayloadAggregatesUnitsSortedByKey() {
        val preset = DrinkPreset(
            id = 7,
            itemId = "custom-abc",
            name = "My Drink",
            brand = "Home",
            category = "Coffee",
            defaultUnit = "cup",
            defaultCaffeineMg = 80,
            isCustom = true,
            barcode = "1234567890123",
            releaseMinutes = 30,
        )
        val units = listOf(
            DrinkUnit(id = 2, drinkId = 7, unitKey = "shot", caffeineMg = 40.0, milliliters = null, grams = null, isDefault = false),
            DrinkUnit(id = 1, drinkId = 7, unitKey = "cup", caffeineMg = 80.0, milliliters = 250.0, grams = null, isDefault = true),
        )
        val payload = SyncPayloads.customDrinkPayload(preset, units)
        assertFalse(payload.has("id"))
        assertFalse(payload.has("syncUuid"))
        val unitsArray = payload.getJSONArray("units")
        assertEquals("cup", unitsArray.getJSONObject(0).getString("unitKey"))
        assertEquals("shot", unitsArray.getJSONObject(1).getString("unitKey"))

        val parsed = SyncPayloads.parseCustomDrinkPayload(payload)
        assertEquals("custom-abc", parsed.preset.itemId)
        assertEquals("My Drink", parsed.preset.name)
        assertEquals("1234567890123", parsed.preset.barcode)
        assertEquals(30, parsed.preset.releaseMinutes)
        assertTrue(parsed.preset.isCustom)
        assertEquals(2, parsed.units.size)
        assertEquals(80.0, parsed.units.first { it.unitKey == "cup" }.caffeineMg, 0.0001)
        assertEquals(250.0, parsed.units.first { it.unitKey == "cup" }.milliliters!!, 0.0001)
    }

    @Test
    fun customDrinkHashIsStableAcrossRoundTrip() {
        val preset = DrinkPreset(itemId = "custom-abc", name = "My Drink", isCustom = true)
        val units = listOf(DrinkUnit(drinkId = 0, unitKey = "cup", caffeineMg = 80.0, milliliters = null, grams = null, isDefault = true))
        val hashBefore = payloadHash(SyncPayloads.customDrinkPayload(preset, units))
        val parsed = SyncPayloads.parseCustomDrinkPayload(SyncPayloads.customDrinkPayload(preset, units))
        val hashAfter = payloadHash(SyncPayloads.customDrinkPayload(parsed.preset, parsed.units))
        assertEquals(hashBefore, hashAfter)
    }

    @Test
    fun customDrinkParseThrowsOnMissingIdentity() {
        val payload = JSONObject().put("name", "No id")
        try {
            SyncPayloads.parseCustomDrinkPayload(payload)
            fail("Expected SyncException")
        } catch (e: SyncException) {
            assertEquals(SyncError.INVALID_RESPONSE, e.kind)
        }
    }

    // ---- Settings ----

    private fun deviceLocalSettings() = UserSettings(
        healthConnectEnabled = true,
        hcSleepEnabled = true,
        hcSleepTimeHour = 3,
        hcSleepTimeMinute = 30,
        automationEnabled = true,
        isOnboardingComplete = true,
        whatsNewSeen = setOf(NewFeature.RingWidget),
        inactivityReminderEnabled = false,
        dailyReminderTimes = setOf("08:00"),
        hcSleepMode = HcSleepMode.SEVEN_DAY_AVERAGE,
        profileFactors = ProfileFactors(
            ageBucket = "30-39",
            weightValue = 75,
            hasInsomnia = true,
            medications = setOf("OralContraceptives"),
        ),
        weeklySleepRota = mapOf(DayOfWeek.MONDAY to LocalTime.of(22, 30)),
        categoryDurationMinutes = mapOf("coffee" to 12),
    )

    @Test
    fun settingsPayloadExcludesDeviceLocalFields() {
        val payload = SyncPayloads.settingsPayload(deviceLocalSettings())
        val forbidden = listOf(
            "healthConnectEnabled", "hcSleepEnabled", "hcSleepTimeHour", "hcSleepTimeMinute",
            "automationEnabled", "isOnboardingComplete", "whatsNewSeen",
            "inactivityReminderEnabled", "dailyReminderTimes",
        )
        for (key in forbidden) {
            assertFalse("Payload must not contain $key", payload.has(key))
        }
        // hcSleepMode is a pure preference and may sync.
        assertEquals(HcSleepMode.SEVEN_DAY_AVERAGE.name, payload.getString("hcSleepMode"))
    }

    @Test
    fun settingsPayloadRoundTripReachesFixedPoint() {
        val settings = deviceLocalSettings()
        val payload = SyncPayloads.settingsPayload(settings)
        val parsed = SyncPayloads.parseSettingsPayload(payload)
        // Parsing the payload yields exactly the syncable subset of the original settings;
        // device-local values are structurally absent from SyncedSettings.
        assertEquals(settings.toSyncedSettings(), parsed)
    }

    @Test
    fun settingsPayloadIgnoresDeviceLocalChanges() {
        // Convergence invariant: applying a remote snapshot only ever writes the synced
        // subset, so two devices that agree on synced fields produce the same payload hash
        // no matter how their device-local state differs.
        val a = deviceLocalSettings()
        val b = a.copy(
            healthConnectEnabled = !a.healthConnectEnabled,
            hcSleepEnabled = !a.hcSleepEnabled,
            hcSleepTimeHour = 7,
            hcSleepTimeMinute = 15,
            automationEnabled = !a.automationEnabled,
            isOnboardingComplete = !a.isOnboardingComplete,
            whatsNewSeen = emptySet(),
            inactivityReminderEnabled = !a.inactivityReminderEnabled,
            dailyReminderTimes = setOf("09:00"),
        )
        assertEquals(
            payloadHash(SyncPayloads.settingsPayload(a)),
            payloadHash(SyncPayloads.settingsPayload(b)),
        )
    }

    @Test
    fun settingsParseCoercesOutOfRangeValuesLikeStorage() {
        val payload = JSONObject()
            .put("recentServingsCount", 99)
            .put("coachToleranceSeedMg", 99_999)
            .put("defaultDurationMinutes", 0)
            .put("sleepTimeHour", 25)
            .put("categoryDurationMinutes", JSONObject().put("coffee", 999))
        val parsed = SyncPayloads.parseSettingsPayload(payload)
        assertEquals(MAX_RECENT_SERVINGS, parsed.recentServingsCount)
        assertEquals(1_000, parsed.coachToleranceSeedMg)
        assertEquals(1, parsed.defaultDurationMinutes)
        assertEquals(23, parsed.sleepTimeHour)
        assertEquals(180, parsed.categoryDurationMinutes["coffee"])
    }

    // ---- Canonical JSON / hashing ----

    @Test
    fun canonicalJsonSortsKeysRecursively() {
        val a = JSONObject().put("b", 1).put("a", JSONObject().put("d", 2).put("c", 3))
        val b = JSONObject().put("a", JSONObject().put("c", 3).put("d", 2)).put("b", 1)
        assertEquals(canonicalJson(a), canonicalJson(b))
        assertEquals(payloadHash(a), payloadHash(b))
    }

    @Test
    fun canonicalJsonNormalizesIntegralDoubles() {
        // A Python server may re-serialize 1.0 as 1.0 while org.json renders Long 1;
        // both must hash identically.
        val intVal = JSONObject().put("q", 1)
        val doubleVal = JSONObject().put("q", 1.0)
        assertEquals(payloadHash(intVal), payloadHash(doubleVal))
        val fractional = JSONObject().put("q", 1.5)
        assertTrue(payloadHash(intVal) != payloadHash(fractional))
    }

    @Test
    fun tombstoneHashIsEmpty() {
        assertEquals("", payloadHash(null))
    }
}
