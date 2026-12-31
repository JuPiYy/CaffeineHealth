package com.uc.caffeine.data

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.uc.caffeine.sync.toSyncedSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression coverage for "synced profile fields can indirectly complete device-local
 * onboarding": a fresh device applying a remote settings snapshot must still get onboarding,
 * while a genuine pre-onboarding install keeps its legacy migration — with or without sync.
 */
class OnboardingSyncIsolationTest {

    private val defaults = UserSettings(use24HourClock = true, timeZoneId = "UTC")

    /** The settings snapshot another device of the same account would push. */
    private fun remoteSettings() = UserSettings(
        halfLifeMinutes = 345,
        sleepThresholdMg = 72,
        sleepTimeHour = 22,
        sleepTimeMinute = 30,
        profileFactors = ProfileFactors(
            weightValue = 75,
            weightUnit = "Kilograms",
            medications = setOf("OralContraceptives"),
        ),
    ).toSyncedSettings()

    @Test
    fun freshDevice_applyingSyncedSettings_doesNotCompleteOnboarding() {
        val prefs = mutablePreferencesOf()

        prefs.writeSyncedSettings(remoteSettings())

        val mapped = prefs.toUserSettings(defaults)
        // The synced values really landed locally...
        assertEquals(345, mapped.halfLifeMinutes)
        assertEquals(75, mapped.profileFactors.weightValue)
        assertEquals(setOf("OralContraceptives"), mapped.profileFactors.medications)
        // ...but onboarding is device-local and was never completed here.
        assertNull(prefs[SettingsKeys.ONBOARDING_COMPLETE])
        assertFalse("onboarding is device-local", mapped.isOnboardingComplete)
    }

    @Test
    fun freshDevice_repeatedSyncApplies_neverCompleteOnboarding() {
        val prefs = mutablePreferencesOf()
        prefs.writeSyncedSettings(remoteSettings())

        // A later apply (remote changed again) must not snapshot onboarding complete either:
        // the legacy-looking values are sync-written and marked as such.
        prefs.writeSyncedSettings(remoteSettings())

        assertNull(prefs[SettingsKeys.ONBOARDING_COMPLETE])
        assertFalse(prefs.toUserSettings(defaults).isOnboardingComplete)
    }

    @Test
    fun freshDevice_syncedSettingsThenLocalOnboarding_completesNormally() {
        val prefs = mutablePreferencesOf()
        prefs.writeSyncedSettings(remoteSettings())

        prefs.writeOnboardingCompletion(
            DerivedOnboardingProfile(
                halfLifeMinutes = 300,
                sleepThresholdMg = 60,
                sleepTimeHour = 23,
                sleepTimeMinute = 0,
            )
        )

        assertTrue(prefs.toUserSettings(defaults).isOnboardingComplete)
    }

    @Test
    fun onboardedDevice_applyingSyncedSettings_staysOnboarded() {
        val prefs = mutablePreferencesOf()
        prefs[SettingsKeys.ONBOARDING_COMPLETE] = true

        prefs.writeSyncedSettings(remoteSettings())

        assertTrue(prefs.toUserSettings(defaults).isOnboardingComplete)
    }

    @Test
    fun genuineLegacyInstall_withoutSync_stillSkipsOnboarding() {
        val prefs = mutablePreferencesOf()
        // Pre-onboarding releases stored these locally; no explicit flag exists.
        prefs[SettingsKeys.HALF_LIFE_MINUTES] = 300
        prefs[SettingsKeys.SLEEP_THRESHOLD_MG] = 60
        prefs[SettingsKeys.SLEEP_TIME_HOUR] = 23
        prefs[SettingsKeys.SLEEP_TIME_MINUTE] = 0

        assertTrue(prefs.toUserSettings(defaults).isOnboardingComplete)
    }

    @Test
    fun genuineLegacyInstall_adoptingSync_keepsOnboardingComplete() {
        val prefs = mutablePreferencesOf()
        prefs[SettingsKeys.HALF_LIFE_MINUTES] = 300
        prefs[SettingsKeys.SLEEP_TIME_HOUR] = 23

        prefs.writeSyncedSettings(remoteSettings())

        // The legacy migration decision is persisted before the sync values land...
        assertEquals(true, prefs[SettingsKeys.ONBOARDING_COMPLETE])
        assertTrue(prefs.toUserSettings(defaults).isOnboardingComplete)
    }
}
