package com.uc.caffeine.sync

import android.content.Context
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores the sync bearer token encrypted with an AES/GCM key that lives in the Android
 * Keystore (non-exportable). The encrypted blob lives in its own SharedPreferences file,
 * which the backup rules exclude (the rules are an allowlist for the settings DataStore
 * only, and sync prefs are additionally excluded explicitly).
 *
 * The key is not user-authentication-gated so background (WorkManager) syncs can read the
 * token; if the key is ever invalidated, loading fails closed and the user simply logs in
 * again. Nothing here is logged.
 */
class SyncTokenStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun save(token: String, userId: String, email: String) {
        val encrypted = encrypt(token)
        prefs.edit()
            .putString(KEY_TOKEN, encrypted)
            .putString(KEY_USER_ID, userId)
            .putString(KEY_EMAIL, email)
            .apply()
    }

    fun loadToken(): String? {
        val encrypted = prefs.getString(KEY_TOKEN, null) ?: return null
        return try {
            decrypt(encrypted)
        } catch (e: Exception) {
            // Key invalidated or blob corrupt: fail closed, never keep a unusable token.
            clear()
            null
        }
    }

    fun userId(): String? = prefs.getString(KEY_USER_ID, null)
    fun email(): String? = prefs.getString(KEY_EMAIL, null)

    /**
     * True only if a token exists AND actually decrypts with the current Keystore key.
     * A stale blob whose key was invalidated must not show the UI as logged in;
     * [loadToken] fails closed and clears it.
     */
    fun isLoggedIn(): Boolean = loadToken() != null

    fun clear() {
        prefs.edit().clear().apply()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv + ciphertext, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val blob = Base64.decode(encoded, Base64.NO_WRAP)
        require(blob.size > IV_SIZE_BYTES) { "Corrupt token blob" }
        val iv = blob.copyOfRange(0, IV_SIZE_BYTES)
        val ciphertext = blob.copyOfRange(IV_SIZE_BYTES, blob.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance("AES", ANDROID_KEY_STORE)
        generator.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or
                    android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val PREFS_NAME = "caffeine_sync_secure"
        private const val KEY_TOKEN = "token"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_EMAIL = "email"
        private const val KEY_ALIAS = "caffeine.sync.token"
        private const val ANDROID_KEY_STORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_SIZE_BYTES = 12
        private const val GCM_TAG_BITS = 128
    }
}
