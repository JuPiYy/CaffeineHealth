package com.uc.caffeine.sync

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.uc.caffeine.data.UserSettings
import com.uc.caffeine.data.toUserSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Maps empty preferences through the real toUserSettings read path, as a fresh device's settingsFlow emits. */
private fun freshMappedSettings(defaults: UserSettings): UserSettings =
    mutablePreferencesOf().toUserSettings(defaults)

/**
 * Regression tests for issue #3: a fresh device (no settings sync meta) must bootstrap from
 * the authoritative remote settings snapshot instead of uploading its untouched local
 * defaults with a fresh version that would overwrite the server.
 *
 * SyncEngine itself needs Android (Room/DataStore), so — the same pattern as
 * [SyncMergeTest] — these tests simulate its exact detect/apply algorithm off-device while
 * every decision rule under test (isUntouchedLocalDefaults, shouldApplyRemote, nextVersion,
 * payload mapping/hashing) is the production code from SyncModels/SyncPayloads.
 */
class SyncBootstrapTest {

    private val settingsKey = SyncCollections.SETTINGS to SyncPayloads.SETTINGS_RECORD_ID

    /** Mirrors the settings-relevant state SyncEngine keeps for one device. */
    private class FakeDevice(
        val deviceId: String,
        var localSettings: UserSettings,
        val defaultSettings: UserSettings = UserSettings(),
    ) {
        var metaVersion: SyncVersion? = null
        var metaDeleted: Boolean = false
        var metaContentHash: String? = null

        fun contentHash(): String = payloadHash(SyncPayloads.settingsPayload(localSettings))

        /** The shared production baseline, exactly as SyncEngine.detectSettingsChange computes it. */
        fun defaultHash(): String = SyncPayloads.freshDefaultPayloadHash(defaultSettings)

        companion object {
            /** A fresh device: empty preferences mapped through the real read path, no sync meta. */
            fun fresh(deviceId: String): FakeDevice {
                val defaults = UserSettings()
                return FakeDevice(deviceId, freshMappedSettings(defaults), defaults)
            }
        }
    }

    /**
     * Mirror of SyncEngine.detectSettingsChange (used for both the outgoing snapshot and the
     * apply-path re-detection): returns the record to upload, or null when a fresh device
     * with untouched defaults must bootstrap instead. Writes meta exactly like the engine.
     */
    private fun detectSettingsChange(device: FakeDevice, nowMillis: Long): SyncRecord? {
        val payload = SyncPayloads.settingsPayload(device.localSettings)
        val hash = payloadHash(payload)
        val previous = device.metaVersion
        if (isUntouchedLocalDefaults(previous != null, hash, device.defaultHash())) return null
        val version = when {
            previous == null || device.metaDeleted || device.metaContentHash != hash ->
                nextVersion(previous, nowMillis, device.deviceId, "change-${device.deviceId}-$nowMillis").also {
                    device.metaVersion = it
                    device.metaDeleted = false
                    device.metaContentHash = hash
                }
            else -> previous
        }
        return SyncRecord(SyncCollections.SETTINGS, SyncPayloads.SETTINGS_RECORD_ID, version, deleted = false, payload)
    }

    /** Mirror of the server contract: higher version tuple wins; exact tie keeps first-stored. */
    private class FakeServer {
        val stored = mutableMapOf<Pair<String, String>, SyncRecord>()

        fun merge(incoming: List<SyncRecord>) {
            for (record in incoming) {
                val current = stored[record.key]
                if (current == null || record.version > current.version) stored[record.key] = record
            }
        }

        fun snapshot(): List<SyncRecord> = stored.values.toList()

        fun settingsRecord(): SyncRecord = stored.getValue(SyncCollections.SETTINGS to SyncPayloads.SETTINGS_RECORD_ID)
    }

    /**
     * Mirror of SyncEngine.applyRemoteSettingsIfNeeded: re-detects local state, applies the
     * remote record when shouldApplyRemote says so, and stores the remote tuple plus the
     * post-apply hash as meta. Returns true when a live remote record was applied.
     */
    private fun applyRemoteSettingsIfNeeded(device: FakeDevice, remoteRecords: List<SyncRecord>, nowMillis: Long): Boolean {
        val remote = remoteRecords.firstOrNull { it.key == settingsKey } ?: return false
        val local = detectSettingsChange(device, nowMillis)
        if (!shouldApplyRemote(local, remote)) return false
        if (remote.deleted) {
            // Settings always exist on a device; a remote tombstone must never wipe them.
            // Re-assert the local settings with a strictly higher version instead.
            device.metaVersion = nextVersion(remote.version, nowMillis, device.deviceId, "change-${device.deviceId}-reassert")
            device.metaDeleted = false
            device.metaContentHash = device.contentHash()
            return false
        }
        val parsed = SyncPayloads.parseSettingsPayload(remote.payload!!)
        // Models SettingsRepository.applySyncedSettings + read-back: only the synced subset
        // is written; device-local state keeps its current local values.
        device.localSettings = device.localSettings.withSyncedSubset(parsed)
        device.metaVersion = remote.version
        device.metaDeleted = false
        device.metaContentHash = device.contentHash()
        return true
    }

    /** The synced subset of [s] copied onto this settings instance (see applySyncedSettings). */
    private fun UserSettings.withSyncedSubset(s: SyncedSettings): UserSettings = copy(
        halfLifeMinutes = s.halfLifeMinutes,
        sleepThresholdMg = s.sleepThresholdMg,
        absorptionRateMinutes = s.absorptionRateMinutes,
        sleepTimeHour = s.sleepTimeHour,
        sleepTimeMinute = s.sleepTimeMinute,
        themeMode = s.themeMode,
        useDynamicColor = s.useDynamicColor,
        expressiveBlur = s.expressiveBlur,
        stickyHomeChart = s.stickyHomeChart,
        homeViewMode = s.homeViewMode,
        use24HourClock = s.use24HourClock,
        dateFormat = s.dateFormat,
        colorPalette = s.colorPalette,
        appFont = s.appFont,
        useSystemTimeZone = s.useSystemTimeZone,
        timeZoneId = s.timeZoneId,
        cyp1a2Genotype = s.cyp1a2Genotype,
        ahrGenotype = s.ahrGenotype,
        hormonalStatus = s.hormonalStatus,
        profileFactors = s.profileFactors,
        hcSleepMode = s.hcSleepMode,
        caffeineCoachEnabled = s.caffeineCoachEnabled,
        coachToleranceEnabled = s.coachToleranceEnabled,
        coachToleranceSeedMg = s.coachToleranceSeedMg,
        recentServingsCount = s.recentServingsCount,
        defaultDurationMinutes = s.defaultDurationMinutes,
        categoryDurationMinutes = s.categoryDurationMinutes,
        drinkDurationMinutes = s.drinkDurationMinutes,
        weeklySleepRotaEnabled = s.weeklySleepRotaEnabled,
        weeklySleepRota = s.weeklySleepRota,
    )

    @Test
    fun untouchedDefaultsPredicateOnlyFiresWithoutMeta() {
        val defaultHash = payloadHash(SyncPayloads.settingsPayload(UserSettings()))
        val editedHash = payloadHash(SyncPayloads.settingsPayload(UserSettings(halfLifeMinutes = 321)))
        assertTrue(isUntouchedLocalDefaults(hasMeta = false, contentHash = defaultHash, defaultContentHash = defaultHash))
        assertFalse(isUntouchedLocalDefaults(hasMeta = false, contentHash = editedHash, defaultContentHash = defaultHash))
        assertFalse(isUntouchedLocalDefaults(hasMeta = true, contentHash = defaultHash, defaultContentHash = defaultHash))
        assertFalse(isUntouchedLocalDefaults(hasMeta = true, contentHash = editedHash, defaultContentHash = defaultHash))
    }

    @Test
    fun freshDeviceBootstrapsFromAuthoritativeRemoteSettings() {
        // Issue #3 reproduction: device A uploaded 321/45; fresh device B must not overwrite
        // the server with its untouched defaults (300/60) on its first sync.
        val server = FakeServer()
        val deviceA = FakeDevice("device-a", UserSettings(halfLifeMinutes = 321, sleepThresholdMg = 45))
        val aRecord = detectSettingsChange(deviceA, nowMillis = 1_000)!!
        server.merge(listOf(aRecord))

        // Fresh device B: factory defaults, no sync meta.
        val deviceB = FakeDevice.fresh("device-b")
        assertEquals(300, deviceB.localSettings.halfLifeMinutes)
        assertEquals(60, deviceB.localSettings.sleepThresholdMg)

        // B's first sync uploads no settings record...
        val bOutgoing = detectSettingsChange(deviceB, nowMillis = 2_000)
        assertNull("untouched defaults must not be uploaded as a new change", bOutgoing)
        assertNull("no meta may be written for an untouched fresh device", deviceB.metaVersion)
        server.merge(listOfNotNull(bOutgoing))

        // ...so the server keeps A's authoritative record, values and version untouched.
        val serverRecord = server.settingsRecord()
        val serverValues = SyncPayloads.parseSettingsPayload(serverRecord.payload!!)
        assertEquals(321, serverValues.halfLifeMinutes)
        assertEquals(45, serverValues.sleepThresholdMg)
        assertEquals(aRecord.version, serverRecord.version)

        // B applies the authoritative snapshot: the remote record bootstraps the device.
        assertTrue(applyRemoteSettingsIfNeeded(deviceB, server.snapshot(), nowMillis = 2_001))
        assertEquals(321, deviceB.localSettings.halfLifeMinutes)
        assertEquals(45, deviceB.localSettings.sleepThresholdMg)
        assertEquals(aRecord.version, deviceB.metaVersion)

        // Second sync converges: B re-uploads at the bootstrapped version, the server keeps
        // its first-stored value on the exact tie, and nothing changes anywhere.
        val bSecond = detectSettingsChange(deviceB, nowMillis = 3_000)
        assertEquals(aRecord.version, bSecond?.version)
        server.merge(listOfNotNull(bSecond))
        applyRemoteSettingsIfNeeded(deviceB, server.snapshot(), nowMillis = 3_001)
        val finalServerValues = SyncPayloads.parseSettingsPayload(server.settingsRecord().payload!!)
        assertEquals(321, finalServerValues.halfLifeMinutes)
        assertEquals(45, finalServerValues.sleepThresholdMg)
        assertEquals(321, deviceB.localSettings.halfLifeMinutes)
        assertEquals(45, deviceB.localSettings.sleepThresholdMg)
        assertEquals(server.settingsRecord().version, deviceB.metaVersion)
    }

    @Test
    fun genuineLocalEditBeforeFirstSyncIsUploadedAndWinsPerConflictRule() {
        // A deliberate pre-first-sync edit (same shape as a pre-sync legacy install with
        // custom values) keeps the normal bump-and-upload conflict behavior.
        val server = FakeServer()
        val deviceA = FakeDevice("device-a", UserSettings(halfLifeMinutes = 321, sleepThresholdMg = 45))
        server.merge(listOf(detectSettingsChange(deviceA, nowMillis = 1_000)!!))

        val deviceB = FakeDevice("device-b", UserSettings(halfLifeMinutes = 400))
        val bOutgoing = detectSettingsChange(deviceB, nowMillis = 2_000)
        assertTrue("a genuine pre-first-sync edit must still be uploaded", bOutgoing != null)
        server.merge(listOfNotNull(bOutgoing))

        // Normal conflict rule: B's fresh version (2_000) beats A's (1_000).
        val serverValues = SyncPayloads.parseSettingsPayload(server.settingsRecord().payload!!)
        assertEquals(400, serverValues.halfLifeMinutes)
        applyRemoteSettingsIfNeeded(deviceB, server.snapshot(), nowMillis = 2_001)
        assertEquals(400, deviceB.localSettings.halfLifeMinutes)
        assertEquals(bOutgoing!!.version, deviceB.metaVersion)
    }

    @Test
    fun freshDeviceAgainstEmptyServerSeedsNothingUntilEdited() {
        // Brand-new account: there is no remote snapshot to bootstrap from, and untouched
        // defaults are still not uploaded — the settings record is seeded by the first
        // genuine edit through the normal path.
        val server = FakeServer()
        val deviceB = FakeDevice.fresh("device-b")

        assertNull(detectSettingsChange(deviceB, nowMillis = 1_000))
        server.merge(emptyList())
        assertTrue(server.stored.isEmpty())
        assertFalse(applyRemoteSettingsIfNeeded(deviceB, server.snapshot(), nowMillis = 1_001))
        assertEquals(300, deviceB.localSettings.halfLifeMinutes)
        assertNull(deviceB.metaVersion)

        deviceB.localSettings = UserSettings(halfLifeMinutes = 350)
        val outgoing = detectSettingsChange(deviceB, nowMillis = 2_000)
        assertTrue(outgoing != null)
        server.merge(listOfNotNull(outgoing))
        val serverValues = SyncPayloads.parseSettingsPayload(server.settingsRecord().payload!!)
        assertEquals(350, serverValues.halfLifeMinutes)
    }

    @Test
    fun deviceWithSyncMetaAlwaysParticipatesEvenWhenValuesEqualDefaults() {
        // Guard against an over-broad fix: once a meta row exists, the settings record takes
        // part in the normal conflict rule even if the values equal the factory defaults.
        val device = FakeDevice.fresh("device-b")
        device.metaVersion = SyncVersion(5_000, 2, "device-b", "change-old")
        device.metaContentHash = device.contentHash()
        val record = detectSettingsChange(device, nowMillis = 6_000)
        assertEquals(SyncVersion(5_000, 2, "device-b", "change-old"), record?.version)
    }

    @Test
    fun editDuringFirstSyncNetworkCallStillWinsViaFreshVersion() {
        // Mirrors the engine's documented re-detection: an edit made while the push is in
        // flight is re-detected in the apply path as a genuine local change with a fresh,
        // higher version, so it participates in the conflict rule instead of being lost.
        val server = FakeServer()
        val deviceA = FakeDevice("device-a", UserSettings(halfLifeMinutes = 321, sleepThresholdMg = 45))
        server.merge(listOf(detectSettingsChange(deviceA, nowMillis = 1_000)!!))

        val deviceB = FakeDevice.fresh("device-b")
        // Outgoing snapshot taken while B is still untouched: no settings record uploaded.
        assertNull(detectSettingsChange(deviceB, nowMillis = 2_000))
        // The user edits a setting while the network call is in flight.
        deviceB.localSettings = UserSettings(sleepThresholdMg = 50)
        // Apply-path re-detection sees a genuine edit (payload differs from defaults) and
        // gives it a fresh version that beats the older remote record.
        assertFalse(applyRemoteSettingsIfNeeded(deviceB, server.snapshot(), nowMillis = 2_500))
        assertEquals(50, deviceB.localSettings.sleepThresholdMg)
        assertEquals(SyncVersion(2_500, 1, "device-b", "change-device-b-2500"), deviceB.metaVersion)

        // The next sync uploads the edited payload and the server takes the newer version.
        val outgoing = detectSettingsChange(deviceB, nowMillis = 3_000)
        server.merge(listOfNotNull(outgoing))
        val serverValues = SyncPayloads.parseSettingsPayload(server.settingsRecord().payload!!)
        assertEquals(50, serverValues.sleepThresholdMg)
    }

    @Test
    fun defaultValuedDeviceBootstrapsThenPostSyncEditWinsNormally() {
        // Whether the default values come from a never-touched device or an explicit
        // default-profile onboarding skip, the synced payload is identical (verified with
        // real mapping code in SyncFreshDeviceDefaultsTest), so both bootstrap from the
        // remote snapshot. The bootstrap is reversible: any edit after it goes through the
        // normal meta-present conflict path and wins when newer.
        val server = FakeServer()
        val deviceA = FakeDevice("device-a", UserSettings(halfLifeMinutes = 321, sleepThresholdMg = 45))
        val aRecord = detectSettingsChange(deviceA, nowMillis = 1_000)!!
        server.merge(listOf(aRecord))

        val deviceB = FakeDevice.fresh("device-b") // default values, no meta
        assertNull(detectSettingsChange(deviceB, nowMillis = 2_000))
        server.merge(emptyList())
        assertTrue(applyRemoteSettingsIfNeeded(deviceB, server.snapshot(), nowMillis = 2_001))
        assertEquals(321, deviceB.localSettings.halfLifeMinutes)
        assertEquals(45, deviceB.localSettings.sleepThresholdMg)

        // Post-bootstrap edit: meta exists now, so the normal conflict path applies.
        deviceB.localSettings = UserSettings(halfLifeMinutes = 333, sleepThresholdMg = 45)
        val outgoing = detectSettingsChange(deviceB, nowMillis = 3_000)
        assertTrue(outgoing != null)
        assertTrue(outgoing!!.version > aRecord.version)
        server.merge(listOf(outgoing))
        val serverValues = SyncPayloads.parseSettingsPayload(server.settingsRecord().payload!!)
        assertEquals(333, serverValues.halfLifeMinutes)
        assertEquals(45, serverValues.sleepThresholdMg)
    }

    @Test
    fun remoteSettingsTombstoneStillReassertsLocalSettings() {
        // Existing tombstone semantics are preserved: a remote settings tombstone must never
        // wipe local settings; the device re-asserts them with a strictly higher version.
        val server = FakeServer()
        val tombstone = SyncRecord(
            SyncCollections.SETTINGS, SyncPayloads.SETTINGS_RECORD_ID,
            SyncVersion(1_000, 1, "device-a", "change-a"), deleted = true, payload = null,
        )
        server.merge(listOf(tombstone))

        // Fresh untouched device B: uploads nothing, then re-asserts against the tombstone.
        val deviceB = FakeDevice.fresh("device-b")
        assertNull(detectSettingsChange(deviceB, nowMillis = 2_000))
        assertFalse(applyRemoteSettingsIfNeeded(deviceB, server.snapshot(), nowMillis = 2_001))
        assertEquals(300, deviceB.localSettings.halfLifeMinutes)
        assertEquals(60, deviceB.localSettings.sleepThresholdMg)
        assertEquals(SyncVersion(2_001, 2, "device-b", "change-device-b-reassert"), deviceB.metaVersion)
        assertFalse(deviceB.metaDeleted)

        // The next sync uploads the re-asserted live record, which beats the older tombstone.
        val outgoing = detectSettingsChange(deviceB, nowMillis = 3_000)
        assertEquals(deviceB.metaVersion, outgoing?.version)
        assertFalse(outgoing!!.deleted)
        server.merge(listOf(outgoing))
        assertFalse(server.settingsRecord().deleted)
        assertEquals(deviceB.metaVersion, server.settingsRecord().version)
    }
}
