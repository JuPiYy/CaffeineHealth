package com.uc.caffeine.sync

import android.content.Context
import java.util.UUID

/**
 * Non-secret sync configuration in its own SharedPreferences file ("caffeine_sync"),
 * excluded from Android backups like the token store. The deviceId is a random UUID
 * generated on first use; it is part of every record's version tuple.
 */
class SyncConfigStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var serverUrl: String
        get() = prefs.getString(KEY_SERVER_URL, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_SERVER_URL, value.trim().trimEnd('/')).apply()
        }

    var autoSyncEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SYNC, true)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_SYNC, value).apply() }

    var lastSuccessMillis: Long
        get() = prefs.getLong(KEY_LAST_SUCCESS, 0L)
        set(value) { prefs.edit().putLong(KEY_LAST_SUCCESS, value).apply() }

    var lastError: String?
        get() = prefs.getString(KEY_LAST_ERROR, null)
        set(value) { prefs.edit().putString(KEY_LAST_ERROR, value).apply() }

    fun deviceId(): String {
        prefs.getString(KEY_DEVICE_ID, null)?.let { return it }
        val generated = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
        return generated
    }

    companion object {
        private const val PREFS_NAME = "caffeine_sync"
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_AUTO_SYNC = "auto_sync"
        private const val KEY_LAST_SUCCESS = "last_success_millis"
        private const val KEY_LAST_ERROR = "last_error"
    }
}
