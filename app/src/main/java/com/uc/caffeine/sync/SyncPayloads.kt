package com.uc.caffeine.sync

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.uc.caffeine.data.AhrGenotype
import com.uc.caffeine.data.AppColorPalette
import com.uc.caffeine.data.AppDateFormat
import com.uc.caffeine.data.AppFont
import com.uc.caffeine.data.Cyp1a2Genotype
import com.uc.caffeine.data.HcSleepMode
import com.uc.caffeine.data.HomeViewMode
import com.uc.caffeine.data.HormonalStatus
import com.uc.caffeine.data.MAX_RECENT_SERVINGS
import com.uc.caffeine.data.ProfileFactors
import com.uc.caffeine.data.ThemeMode
import com.uc.caffeine.data.UserSettings
import com.uc.caffeine.data.toUserSettings
import com.uc.caffeine.data.model.ConsumptionEntry
import com.uc.caffeine.data.model.DEFAULT_CONSUMPTION_DURATION_MINUTES
import com.uc.caffeine.data.model.DrinkPreset
import com.uc.caffeine.data.model.DrinkUnit
import com.uc.caffeine.util.CaffeineTolerance
import com.uc.caffeine.util.coerceConsumptionDuration
import com.uc.caffeine.util.coerceReleaseMinutes
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalTime

/**
 * The subset of [UserSettings] that may leave the device. Device- and permission-bound
 * state is deliberately absent so a remote snapshot can never enable Health Connect,
 * automation, notifications or onboarding state on another device:
 * healthConnectEnabled, hcSleepEnabled, hcSleepTimeHour/Minute, automationEnabled,
 * isOnboardingComplete, whatsNewSeen, inactivityReminderEnabled, dailyReminderTimes.
 * hcSleepMode is a pure preference and syncs; the actual Health Connect grants stay local.
 */
data class SyncedSettings(
    val halfLifeMinutes: Int,
    val sleepThresholdMg: Int,
    val absorptionRateMinutes: Int,
    val sleepTimeHour: Int,
    val sleepTimeMinute: Int,
    val themeMode: ThemeMode,
    val useDynamicColor: Boolean,
    val expressiveBlur: Boolean,
    val stickyHomeChart: Boolean,
    val homeViewMode: HomeViewMode,
    val use24HourClock: Boolean,
    val dateFormat: AppDateFormat,
    val colorPalette: AppColorPalette,
    val appFont: AppFont,
    val useSystemTimeZone: Boolean,
    val timeZoneId: String,
    val cyp1a2Genotype: Cyp1a2Genotype,
    val ahrGenotype: AhrGenotype,
    val hormonalStatus: HormonalStatus,
    val profileFactors: ProfileFactors,
    val hcSleepMode: HcSleepMode,
    val caffeineCoachEnabled: Boolean,
    val coachToleranceEnabled: Boolean,
    val coachToleranceSeedMg: Int,
    val recentServingsCount: Int,
    val defaultDurationMinutes: Int,
    val categoryDurationMinutes: Map<String, Int>,
    val drinkDurationMinutes: Map<String, Int>,
    val weeklySleepRotaEnabled: Boolean,
    val weeklySleepRota: Map<DayOfWeek, LocalTime>,
)

/** Extracts the syncable subset, applying the same coercions the DataStore read-back applies. */
fun UserSettings.toSyncedSettings(): SyncedSettings = SyncedSettings(
    halfLifeMinutes = halfLifeMinutes,
    sleepThresholdMg = sleepThresholdMg,
    absorptionRateMinutes = absorptionRateMinutes,
    sleepTimeHour = sleepTimeHour,
    sleepTimeMinute = sleepTimeMinute,
    themeMode = themeMode,
    useDynamicColor = useDynamicColor,
    expressiveBlur = expressiveBlur,
    stickyHomeChart = stickyHomeChart,
    homeViewMode = homeViewMode,
    use24HourClock = use24HourClock,
    dateFormat = dateFormat,
    colorPalette = colorPalette,
    appFont = appFont,
    useSystemTimeZone = useSystemTimeZone,
    timeZoneId = timeZoneId,
    cyp1a2Genotype = cyp1a2Genotype,
    ahrGenotype = ahrGenotype,
    hormonalStatus = hormonalStatus,
    profileFactors = profileFactors,
    hcSleepMode = hcSleepMode,
    caffeineCoachEnabled = caffeineCoachEnabled,
    coachToleranceEnabled = coachToleranceEnabled,
    coachToleranceSeedMg = coachToleranceSeedMg.coerceIn(0, CaffeineTolerance.MAX_SEED_MG_PER_DAY),
    recentServingsCount = recentServingsCount.coerceIn(0, MAX_RECENT_SERVINGS),
    defaultDurationMinutes = coerceConsumptionDuration(defaultDurationMinutes),
    categoryDurationMinutes = categoryDurationMinutes.mapValues { coerceConsumptionDuration(it.value) },
    drinkDurationMinutes = drinkDurationMinutes.mapValues { coerceConsumptionDuration(it.value) },
    weeklySleepRotaEnabled = weeklySleepRotaEnabled,
    weeklySleepRota = weeklySleepRota,
)

data class ParsedCustomDrink(
    val preset: DrinkPreset,
    val units: List<DrinkUnit>,
)

/**
 * Payload mapping between Room/DataStore models and the wire JSON objects.
 * Pure JVM code (org.json) so the mapping is unit-testable off-device.
 * Local autoIncrement ids, Health-Connect ids and syncUuids never enter a payload:
 * record identity is the recordId (the syncUuid), not payload data.
 */
object SyncPayloads {

    const val SETTINGS_RECORD_ID = "user_settings"

    /** Prefix for deterministic identities of pre-sync legacy consumption rows. */
    const val LEGACY_ID_PREFIX = "legacy-"

    /**
     * Deterministic record identity for a legacy consumption row without a syncUuid:
     * the SHA-256 of its full canonical payload. Identical old rows (e.g. the same backup
     * restored on two devices) map to the same record and merge instead of duplicating.
     * Limit: two truly identical rows on ONE device are indistinguishable by content —
     * the engine leaves the second one local-only rather than merging distinct rows.
     */
    fun legacyConsumptionRecordId(entry: ConsumptionEntry): String =
        LEGACY_ID_PREFIX + payloadHash(consumptionPayload(entry))

    fun consumptionPayload(entry: ConsumptionEntry): JSONObject = JSONObject().apply {
        put("drinkName", entry.drinkName)
        put("caffeineMg", entry.caffeineMg)
        put("emoji", entry.emoji)
        put("presetItemId", entry.presetItemId)
        put("quantity", entry.quantity)
        put("unitKey", entry.unitKey)
        put("unitCaffeineMg", entry.unitCaffeineMg)
        put("imageName", entry.imageName)
        put("absorptionRate", entry.absorptionRate)
        put("startedAtMillis", entry.startedAtMillis)
        put("durationMinutes", entry.durationMinutes)
    }

    /** Rebuilds a manual entry from a remote payload; local id and HC id stay local.
     *  Throws [SyncException(INVALID_RESPONSE)] on missing/malformed required fields. */
    fun parseConsumptionPayload(payload: JSONObject, syncUuid: String): ConsumptionEntry = try {
        ConsumptionEntry(
            id = 0,
            drinkName = payload.getString("drinkName"),
            caffeineMg = payload.getInt("caffeineMg"),
            emoji = payload.optString("emoji", "☕"),
            presetItemId = payload.optString("presetItemId", ""),
            quantity = payload.optDouble("quantity", 1.0),
            unitKey = payload.optString("unitKey", ""),
            unitCaffeineMg = payload.optDouble("unitCaffeineMg", 0.0),
            imageName = payload.optString("imageName", ""),
            absorptionRate = payload.optInt("absorptionRate", 45),
            startedAtMillis = payload.getLong("startedAtMillis"),
            durationMinutes = payload.optInt("durationMinutes", DEFAULT_CONSUMPTION_DURATION_MINUTES),
            healthConnectRecordId = null,
            syncUuid = syncUuid,
        )
    } catch (e: SyncException) {
        throw e
    } catch (e: Exception) {
        throw SyncException(SyncError.INVALID_RESPONSE, detail = "Malformed consumption payload")
    }

    /** Custom drink + its units as ONE aggregated record. Units are sorted for a stable hash. */
    fun customDrinkPayload(preset: DrinkPreset, units: List<DrinkUnit>): JSONObject = JSONObject().apply {
        put("itemId", preset.itemId)
        put("name", preset.name)
        put("brand", preset.brand)
        put("description", preset.description ?: JSONObject.NULL)
        put("category", preset.category)
        put("imageName", preset.imageName)
        put("emoji", preset.emoji)
        put("absorptionRate", preset.absorptionRate)
        put("relevance", preset.relevance)
        put("defaultUnit", preset.defaultUnit)
        put("defaultCaffeineMg", preset.defaultCaffeineMg)
        put("barcode", preset.barcode ?: JSONObject.NULL)
        put("releaseMinutes", preset.releaseMinutes ?: JSONObject.NULL)
        val unitsArray = JSONArray()
        for (unit in units.sortedBy { it.unitKey }) {
            unitsArray.put(JSONObject().apply {
                put("unitKey", unit.unitKey)
                put("caffeineMg", unit.caffeineMg)
                put("milliliters", unit.milliliters ?: JSONObject.NULL)
                put("grams", unit.grams ?: JSONObject.NULL)
                put("isDefault", unit.isDefault)
            })
        }
        put("units", unitsArray)
    }

    /** Throws [SyncException(INVALID_RESPONSE)] on missing/malformed required fields. */
    fun parseCustomDrinkPayload(payload: JSONObject): ParsedCustomDrink = try {
        val preset = DrinkPreset(
            id = 0,
            itemId = payload.getString("itemId").also {
                if (it.isBlank()) throw SyncException(SyncError.INVALID_RESPONSE, detail = "customDrink without itemId")
            },
            name = payload.getString("name"),
            brand = payload.optString("brand", ""),
            description = payload.optString("description").takeIf { !payload.isNull("description") },
            category = payload.optString("category", "Coffee"),
            imageName = payload.optString("imageName", ""),
            emoji = payload.optString("emoji", "☕"),
            absorptionRate = payload.optInt("absorptionRate", 45),
            relevance = payload.optInt("relevance", 0),
            defaultUnit = payload.optString("defaultUnit", "cup"),
            defaultCaffeineMg = payload.optInt("defaultCaffeineMg", 0),
            isCustom = true,
            barcode = payload.optString("barcode").takeIf { !payload.isNull("barcode") && it.isNotEmpty() },
            releaseMinutes = payload.optInt("releaseMinutes", 0)
                .takeIf { !payload.isNull("releaseMinutes") && it > 0 }
                ?.let(::coerceReleaseMinutes),
        )
        val unitsArray = payload.optJSONArray("units") ?: JSONArray()
        val units = (0 until unitsArray.length()).map { i ->
            val u = unitsArray.optJSONObject(i)
                ?: throw SyncException(SyncError.INVALID_RESPONSE, detail = "Malformed unit entry")
            DrinkUnit(
                id = 0,
                drinkId = 0,
                unitKey = u.getString("unitKey"),
                caffeineMg = u.optDouble("caffeineMg", 0.0),
                milliliters = if (u.isNull("milliliters")) null else u.optDouble("milliliters"),
                grams = if (u.isNull("grams")) null else u.optDouble("grams"),
                isDefault = u.optBoolean("isDefault", false),
            )
        }
        ParsedCustomDrink(preset, units)
    } catch (e: SyncException) {
        throw e
    } catch (e: Exception) {
        throw SyncException(SyncError.INVALID_RESPONSE, detail = "Malformed customDrink payload")
    }

    fun settingsPayload(settings: UserSettings): JSONObject {
        val s = settings.toSyncedSettings()
        return JSONObject().apply {
            put("halfLifeMinutes", s.halfLifeMinutes)
            put("sleepThresholdMg", s.sleepThresholdMg)
            put("absorptionRateMinutes", s.absorptionRateMinutes)
            put("sleepTimeHour", s.sleepTimeHour)
            put("sleepTimeMinute", s.sleepTimeMinute)
            put("themeMode", s.themeMode.name)
            put("useDynamicColor", s.useDynamicColor)
            put("expressiveBlur", s.expressiveBlur)
            put("stickyHomeChart", s.stickyHomeChart)
            put("homeViewMode", s.homeViewMode.name)
            put("use24HourClock", s.use24HourClock)
            put("dateFormat", s.dateFormat.name)
            put("colorPalette", s.colorPalette.name)
            put("appFont", s.appFont.name)
            put("useSystemTimeZone", s.useSystemTimeZone)
            put("timeZoneId", s.timeZoneId)
            put("cyp1a2Genotype", s.cyp1a2Genotype.name)
            put("ahrGenotype", s.ahrGenotype.name)
            put("hormonalStatus", s.hormonalStatus.name)
            val pf = s.profileFactors
            put("profileAgeBucket", pf.ageBucket ?: JSONObject.NULL)
            put("profileWeightValue", pf.weightValue)
            put("profileWeightUnit", pf.weightUnit)
            put("profileHasInsomnia", pf.hasInsomnia ?: JSONObject.NULL)
            put("profileSmokingHabit", pf.smokingHabit ?: JSONObject.NULL)
            put("profileHeavyAlcohol", pf.heavyAlcohol ?: JSONObject.NULL)
            put("profileHeavyCaffeine", pf.heavyCaffeine ?: JSONObject.NULL)
            put("profileLiverDisease", pf.liverDisease ?: JSONObject.NULL)
            put("profileMedications", JSONArray(pf.medications.sorted()))
            put("hcSleepMode", s.hcSleepMode.name)
            put("caffeineCoachEnabled", s.caffeineCoachEnabled)
            put("coachToleranceEnabled", s.coachToleranceEnabled)
            put("coachToleranceSeedMg", s.coachToleranceSeedMg)
            put("recentServingsCount", s.recentServingsCount)
            put("defaultDurationMinutes", s.defaultDurationMinutes)
            put("categoryDurationMinutes", JSONObject(s.categoryDurationMinutes.toSortedMap()))
            put("drinkDurationMinutes", JSONObject(s.drinkDurationMinutes.toSortedMap()))
            put("weeklySleepRotaEnabled", s.weeklySleepRotaEnabled)
            put("weeklySleepRota", JSONObject().apply {
                s.weeklySleepRota.toSortedMap(compareBy { it.name }).forEach { (day, time) ->
                    put(day.name, "%02d:%02d".format(time.hour, time.minute))
                }
            })
        }
    }

    /**
     * Hash of the settings payload a genuinely fresh device — empty preferences — maps to at
     * call time, computed through the same [toUserSettings] mapping the settingsFlow read
     * uses. SyncEngine's first-sync guard compares the current payload hash against this
     * baseline (issue #3). Deriving the baseline from raw [defaultSettings] instead would
     * freeze locale-dependent fields: [AppDateFormat.fromStorage] re-evaluates the current
     * default locale on every read, while defaultSettings.dateFormat was captured at
     * repository creation, so after a locale change before the first sync (AppLocale.select
     * under API < 33 sets the default locale and recreates the activity; the activity-scoped
     * ViewModel/SyncEngine path survives it) the two hashes would diverge and untouched
     * defaults would be uploaded over newer remote settings.
     *
     * Semantics: the baseline moves with the current locale. A persisted synced value equal
     * to the baseline — including value-equal persisted defaults — is not an edit and is not
     * uploaded; a persisted value diverging from it (including a DATE_FORMAT left over from
     * a previous locale) is an explicit stored value and counts as a genuine local deviation
     * that keeps the normal bump-and-upload conflict path, exactly like any other field.
     */
    fun freshDefaultPayloadHash(defaultSettings: UserSettings): String =
        payloadHash(settingsPayload(mutablePreferencesOf().toUserSettings(defaultSettings)))

    /** Parses a remote settings payload; values are coerced exactly like the DataStore read-back.
     *  Throws [SyncException(INVALID_RESPONSE)] if the payload is structurally malformed. */
    fun parseSettingsPayload(payload: JSONObject): SyncedSettings = try {
        parseSettingsPayloadLenient(payload)
    } catch (e: SyncException) {
        throw e
    } catch (e: Exception) {
        throw SyncException(SyncError.INVALID_RESPONSE, detail = "Malformed settings payload")
    }

    private fun parseSettingsPayloadLenient(payload: JSONObject): SyncedSettings {
        val pf = ProfileFactors(
            ageBucket = payload.optString("profileAgeBucket").takeIf { !payload.isNull("profileAgeBucket") && it.isNotEmpty() },
            weightValue = payload.optInt("profileWeightValue", 60),
            weightUnit = payload.optString("profileWeightUnit", "Kilograms").ifEmpty { "Kilograms" },
            hasInsomnia = payload.optBoolean("profileHasInsomnia").takeIf { !payload.isNull("profileHasInsomnia") },
            smokingHabit = payload.optString("profileSmokingHabit").takeIf { !payload.isNull("profileSmokingHabit") && it.isNotEmpty() },
            heavyAlcohol = payload.optBoolean("profileHeavyAlcohol").takeIf { !payload.isNull("profileHeavyAlcohol") },
            heavyCaffeine = payload.optBoolean("profileHeavyCaffeine").takeIf { !payload.isNull("profileHeavyCaffeine") },
            liverDisease = payload.optString("profileLiverDisease").takeIf { !payload.isNull("profileLiverDisease") && it.isNotEmpty() },
            medications = payload.optJSONArray("profileMedications")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } }.toSet()
            } ?: emptySet(),
        )
        return SyncedSettings(
            halfLifeMinutes = payload.optInt("halfLifeMinutes", 300),
            sleepThresholdMg = payload.optInt("sleepThresholdMg", 60),
            absorptionRateMinutes = payload.optInt("absorptionRateMinutes", 45),
            sleepTimeHour = payload.optInt("sleepTimeHour", 23).coerceIn(0, 23),
            sleepTimeMinute = payload.optInt("sleepTimeMinute", 0).coerceIn(0, 59),
            themeMode = ThemeMode.fromStorage(payload.optString("themeMode")),
            useDynamicColor = payload.optBoolean("useDynamicColor", true),
            expressiveBlur = payload.optBoolean("expressiveBlur", true),
            stickyHomeChart = payload.optBoolean("stickyHomeChart", false),
            homeViewMode = HomeViewMode.fromStorage(payload.optString("homeViewMode")),
            use24HourClock = payload.optBoolean("use24HourClock", false),
            dateFormat = AppDateFormat.fromStorage(payload.optString("dateFormat")),
            colorPalette = payload.optString("colorPalette").takeIf { it.isNotEmpty() }
                ?.let { AppColorPalette.fromStorage(it) } ?: AppColorPalette.DYNAMIC,
            appFont = AppFont.fromStorage(payload.optString("appFont")),
            useSystemTimeZone = payload.optBoolean("useSystemTimeZone", true),
            timeZoneId = payload.optString("timeZoneId").ifEmpty { java.time.ZoneId.systemDefault().id },
            cyp1a2Genotype = Cyp1a2Genotype.fromStorage(payload.optString("cyp1a2Genotype")),
            ahrGenotype = AhrGenotype.fromStorage(payload.optString("ahrGenotype")),
            hormonalStatus = HormonalStatus.fromStorage(payload.optString("hormonalStatus")),
            profileFactors = pf,
            hcSleepMode = HcSleepMode.fromStorage(payload.optString("hcSleepMode")),
            caffeineCoachEnabled = payload.optBoolean("caffeineCoachEnabled", true),
            coachToleranceEnabled = payload.optBoolean("coachToleranceEnabled", false),
            coachToleranceSeedMg = payload.optInt("coachToleranceSeedMg", 0)
                .coerceIn(0, CaffeineTolerance.MAX_SEED_MG_PER_DAY),
            recentServingsCount = payload.optInt("recentServingsCount", com.uc.caffeine.data.DEFAULT_RECENT_SERVINGS)
                .coerceIn(0, MAX_RECENT_SERVINGS),
            defaultDurationMinutes = coerceConsumptionDuration(
                payload.optInt("defaultDurationMinutes", DEFAULT_CONSUMPTION_DURATION_MINUTES)
            ),
            categoryDurationMinutes = payload.optJSONObject("categoryDurationMinutes").toCoercedDurationMap(),
            drinkDurationMinutes = payload.optJSONObject("drinkDurationMinutes").toCoercedDurationMap(),
            weeklySleepRotaEnabled = payload.optBoolean("weeklySleepRotaEnabled", false),
            weeklySleepRota = payload.optJSONObject("weeklySleepRota")?.let { obj ->
                buildMap {
                    obj.keys().forEach { key ->
                        val day = runCatching { DayOfWeek.valueOf(key) }.getOrNull() ?: return@forEach
                        val parts = obj.optString(key).split(":", limit = 2)
                        val hour = parts.getOrNull(0)?.toIntOrNull()?.takeIf { it in 0..23 } ?: return@forEach
                        val minute = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 0..59 } ?: return@forEach
                        put(day, LocalTime.of(hour, minute))
                    }
                }
            } ?: emptyMap(),
        )
    }

    private fun JSONObject?.toCoercedDurationMap(): Map<String, Int> {
        if (this == null) return emptyMap()
        return buildMap {
            keys().forEach { key ->
                val minutes = optInt(key, -1).takeIf { it > 0 } ?: return@forEach
                put(key, coerceConsumptionDuration(minutes))
            }
        }
    }
}
