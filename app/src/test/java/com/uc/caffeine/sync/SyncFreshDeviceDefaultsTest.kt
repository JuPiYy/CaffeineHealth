package com.uc.caffeine.sync

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.uc.caffeine.data.AppDateFormat
import com.uc.caffeine.data.DerivedOnboardingProfile
import com.uc.caffeine.data.NewFeature
import com.uc.caffeine.data.ProfileFactors
import com.uc.caffeine.data.SettingsKeys
import com.uc.caffeine.data.UserSettings
import com.uc.caffeine.data.toUserSettings
import com.uc.caffeine.data.writeOnboardingCompletion
import com.uc.caffeine.data.writeProfileFactors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.util.Locale

/**
 * Verifies — with the real production mapping code, not a simulation — the input invariant
 * the SyncEngine first-sync guard [isUntouchedLocalDefaults] relies on: on a device that has
 * never synced (no settings meta), the payload mapped from DataStore preferences hashes
 * identically to the payload of SettingsRepository.defaultSettings exactly when the stored
 * synced values are the factory defaults, so the guard fires and the device bootstraps from
 * the remote snapshot instead of uploading defaults that would overwrite it (issue #3).
 *
 * Complements [SyncBootstrapTest], which simulates the engine flow off-device: this class
 * executes the actual toUserSettings / settingsPayload / payloadHash code the engine calls,
 * including the real onboarding prefs writers. It does not instantiate SyncEngine itself —
 * that needs a real Android Context, Room and DataStore, which the project's JVM test setup
 * (JUnit4 + org.json; no Robolectric, room-testing or mocking framework) cannot provide,
 * and no emulator/device is attached for androidTest. The engine's Room/DataStore wiring
 * therefore remains covered only by the SyncBootstrapTest simulation.
 */
class SyncFreshDeviceDefaultsTest {

    /** Mirrors SettingsRepository.defaultSettings (minus the android-only 24h-format call). */
    private fun deviceDefaults(use24HourClock: Boolean = false) = UserSettings(
        use24HourClock = use24HourClock,
        dateFormat = AppDateFormat.fromLocale(Locale.getDefault()),
        timeZoneId = ZoneId.systemDefault().id,
    )

    private fun syncedHash(prefs: MutablePreferences, defaults: UserSettings): String =
        payloadHash(SyncPayloads.settingsPayload(prefs.toUserSettings(defaults)))

    private fun defaultHash(defaults: UserSettings): String =
        payloadHash(SyncPayloads.settingsPayload(defaults))

    /** The guard exactly as SyncEngine.detectSettingsChange evaluates it when meta == null. */
    private fun guardFires(prefs: MutablePreferences, defaults: UserSettings): Boolean =
        isUntouchedLocalDefaults(
            hasMeta = false,
            contentHash = syncedHash(prefs, defaults),
            defaultContentHash = defaultHash(defaults),
        )

    @Test
    fun emptyPreferencesMapToDefaultPayloadHashAcrossLocales() {
        // The riskiest alignment: toUserSettings falls back to AppDateFormat.fromStorage(null)
        // (== fromLocale(default locale)) while defaultSettings uses fromLocale directly, and
        // use24HourClock/timeZoneId fall back to defaultSettings. Verify with real code that a
        // fresh read hashes identically to the defaults for every date-format branch.
        val original = Locale.getDefault()
        try {
            for (locale in listOf(Locale.US, Locale.GERMANY, Locale.JAPAN)) {
                Locale.setDefault(locale)
                for (use24HourClock in listOf(false, true)) {
                    val defaults = deviceDefaults(use24HourClock)
                    assertTrue(
                        "empty prefs must look untouched (locale=$locale, 24h=$use24HourClock)",
                        guardFires(mutablePreferencesOf(), defaults),
                    )
                }
            }
        } finally {
            Locale.setDefault(original)
        }
    }

    @Test
    fun persistedFactoryDefaultKeysWithoutOnboardingFlagStillLookUntouched() {
        // Fresh device whose app wrote the factory-default values into prefs (e.g. a settings
        // screen writing through current values) but with no onboarding flag and no sync meta.
        // The values are still the defaults, so the guard must fire: uploading them would
        // overwrite remote values with defaults (issue #3). Whether those raw keys imply a
        // legacy install for ONBOARDING is issue #2's device-local marker logic; onboarding
        // state is not part of the sync payload and cannot affect this hash.
        val defaults = deviceDefaults()
        val prefs = mutablePreferencesOf()
        prefs[SettingsKeys.HALF_LIFE_MINUTES] = defaults.halfLifeMinutes
        prefs[SettingsKeys.SLEEP_THRESHOLD_MG] = defaults.sleepThresholdMg
        prefs[SettingsKeys.SLEEP_TIME_HOUR] = defaults.sleepTimeHour
        prefs[SettingsKeys.SLEEP_TIME_MINUTE] = defaults.sleepTimeMinute
        assertTrue(guardFires(prefs, defaults))
    }

    @Test
    fun explicitDefaultProfileOnboardingSkipStillLooksUntouched() {
        // OnboardingViewModel.skipWithDefaultProfile -> completeOnboarding(defaultProfile,
        // factors = null): persists the default profile keys + ONBOARDING_COMPLETE (and
        // whatsNewSeen) but no profile factors. isOnboardingComplete and whatsNewSeen are
        // deliberately excluded from SyncedSettings, so the synced payload is identical to
        // the factory defaults and the guard fires: the device bootstraps from the remote
        // snapshot instead of uploading.
        //
        // This is deliberate, not an oversight: the payload carries no information beyond
        // the defaults, and uploading it with a fresh version would recreate the issue #3
        // bug (server values overwritten with 300/60) for the common install -> skip ->
        // sync flow. Onboarding state is device-local (issue #2), so it must not influence
        // what leaves the device; the effective onboarding boolean is additionally unusable
        // as a signal while issue #2's hasLegacyProfilePrefs fallback can set it from mere
        // key presence. Any post-sync edit goes through the normal meta-present conflict
        // path and wins if newer (see SyncBootstrapTest). Genuine choices that change
        // values away from the defaults are detected by the hash — see the tests below.
        val defaults = deviceDefaults()
        val prefs = mutablePreferencesOf()
        // OnboardingProfileCalculator.defaultProfile == DerivedOnboardingProfile(300, 60, 23, 0)
        prefs.writeOnboardingCompletion(DerivedOnboardingProfile(300, 60, 23, 0))
        prefs[SettingsKeys.WHATS_NEW_SEEN] = NewFeature.entries.map { it.name }.toSet()
        // factors == null on the skip path: no profile factor keys are written.

        val mapped = prefs.toUserSettings(defaults)
        assertTrue(mapped.isOnboardingComplete) // the explicit local onboarding did happen
        assertEquals(defaults.profileFactors, mapped.profileFactors) // but no factors persisted
        assertTrue(guardFires(prefs, defaults)) // so the synced payload is still the defaults
    }

    @Test
    fun onboardingWithNonDefaultProfileDoesNotLookUntouched() {
        // Questionnaire path with a derived non-default profile: a genuine pre-first-sync
        // choice that changes values must keep the normal bump-and-upload conflict path.
        val defaults = deviceDefaults()
        val prefs = mutablePreferencesOf()
        prefs.writeOnboardingCompletion(DerivedOnboardingProfile(345, 72, 22, 30))
        assertFalse(guardFires(prefs, defaults))
    }

    @Test
    fun onboardingWithProfileFactorsDoesNotLookUntouched() {
        // completeOnboarding(profile, factors != null) persists profile factors, which are
        // part of the synced payload, so the guard must not fire even if the profile
        // values themselves equal the defaults.
        val defaults = deviceDefaults()
        val prefs = mutablePreferencesOf()
        prefs.writeOnboardingCompletion(DerivedOnboardingProfile(300, 60, 23, 0))
        prefs.writeProfileFactors(ProfileFactors(ageBucket = "30-39", weightValue = 75))
        assertFalse(guardFires(prefs, defaults))
    }

    @Test
    fun genuineEditKeyDoesNotLookUntouched() {
        val defaults = deviceDefaults()
        val prefs = mutablePreferencesOf()
        prefs[SettingsKeys.HALF_LIFE_MINUTES] = 321
        assertFalse(guardFires(prefs, defaults))
    }

    @Test
    fun deviceLocalKeysNeverAffectThePayloadHash() {
        // Onboarding flag, Health Connect and reminder prefs are excluded from
        // SyncedSettings, so they can neither make a device look "edited" to the guard nor
        // influence the sync decision (issue #2 keeps onboarding device-local).
        val defaults = deviceDefaults()
        val prefs = mutablePreferencesOf()
        prefs[SettingsKeys.ONBOARDING_COMPLETE] = true
        prefs[SettingsKeys.HEALTH_CONNECT_ENABLED] = true
        prefs[SettingsKeys.INACTIVITY_REMINDER_ENABLED] = false
        prefs[SettingsKeys.WHATS_NEW_SEEN] = setOf(NewFeature.RingWidget.name)
        assertEquals(defaultHash(defaults), syncedHash(prefs, defaults))
    }
}
