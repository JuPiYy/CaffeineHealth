package com.uc.caffeine.sync

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** User-facing error kinds; the UI maps them to localized strings. Never carries secrets. */
enum class SyncError {
    INVALID_URL,
    NETWORK,
    AUTH,
    NOT_LOGGED_IN,
    SERVER,
    INVALID_RESPONSE,
}

class SyncException(val kind: SyncError, val httpCode: Int = 0, detail: String? = null) :
    Exception(detail?.take(200) ?: kind.name)

data class SyncAuthResult(val token: String, val userId: String)

data class SyncPushResult(val serverTimeMillis: Long, val records: List<SyncRecord>)

/**
 * Minimal blocking HTTP client for the sync backend contract, built on HttpURLConnection
 * and org.json like the rest of the app's network code. Call from Dispatchers.IO.
 *
 * HTTPS is enforced for every non-local server URL; plain HTTP is only accepted for
 * loopback hosts (emulator/desktop development). No tokens or passwords are ever logged.
 */
class SyncHttpClient(baseUrl: String) {

    private val baseUrl: String

    init {
        this.baseUrl = normalizeAndValidate(baseUrl)
    }

    fun register(email: String, password: String): SyncAuthResult =
        parseAuth(request("POST", "/v1/auth/register", authBody(email, password), token = null))

    fun login(email: String, password: String): SyncAuthResult =
        parseAuth(request("POST", "/v1/auth/login", authBody(email, password), token = null))

    fun logout(token: String) {
        request("POST", "/v1/auth/logout", body = null, token = token)
    }

    /** Deletes the server account, all tokens and all sync data (204 on success). */
    fun deleteAccount(token: String) {
        request("DELETE", "/v1/account", body = null, token = token)
    }

    fun pushSnapshot(token: String, deviceId: String, records: List<SyncRecord>): SyncPushResult {
        val recordsArray = JSONArray()
        for (record in records) recordsArray.put(record.toWireJson())
        val body = JSONObject().apply {
            put("deviceId", deviceId)
            put("records", recordsArray)
        }
        val response = request("POST", "/v1/sync", body, token)
            ?: throw SyncException(SyncError.INVALID_RESPONSE, detail = "Empty sync response")
        val responseRecords = response.optJSONArray("records")
            ?: throw SyncException(SyncError.INVALID_RESPONSE, detail = "Sync response without records")
        // Unknown future collections are skipped (toSyncRecord returns null); malformed known
        // records throw, so a partial snapshot is never treated as success.
        val recordsOut = (0 until responseRecords.length()).mapNotNull { i ->
            val obj = responseRecords.optJSONObject(i)
                ?: throw SyncException(SyncError.INVALID_RESPONSE, detail = "Non-object record in response")
            obj.toSyncRecord()
        }
        return SyncPushResult(
            serverTimeMillis = response.optLong("serverTimeMillis", 0L),
            records = recordsOut,
        )
    }

    private fun authBody(email: String, password: String) = JSONObject().apply {
        put("email", email)
        put("password", password)
    }

    internal fun parseAuth(response: JSONObject?): SyncAuthResult {
        if (response == null) throw SyncException(SyncError.INVALID_RESPONSE, detail = "Empty auth response")
        val token = response.optString("token").takeIf { it.isNotEmpty() }
            ?: throw SyncException(SyncError.INVALID_RESPONSE, detail = "Auth response without token")
        val userId = response.optString("userId").takeIf { it.isNotEmpty() }
            ?: throw SyncException(SyncError.INVALID_RESPONSE, detail = "Auth response without userId")
        return SyncAuthResult(token = token, userId = userId)
    }

    /** Returns the parsed body, or null for 204/empty responses. */
    private fun request(method: String, path: String, body: JSONObject?, token: String?): JSONObject? {
        val connection = try {
            (URL(baseUrl + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/json")
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                if (token != null) setRequestProperty("Authorization", "Bearer $token")
            }
        } catch (e: Exception) {
            throw SyncException(SyncError.INVALID_URL, detail = e.message)
        }

        try {
            if (body != null) {
                val bytes = body.toString().toByteArray(Charsets.UTF_8)
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            if (status !in 200..299) {
                throw mapErrorStatus(status, connection)
            }
            if (status == HttpURLConnection.HTTP_NO_CONTENT) return null
            val text = connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            if (text.isBlank()) return null
            return try {
                JSONObject(text)
            } catch (e: Exception) {
                throw SyncException(SyncError.INVALID_RESPONSE, status, "Unparseable response")
            }
        } catch (e: SyncException) {
            throw e
        } catch (e: java.net.SocketTimeoutException) {
            throw SyncException(SyncError.NETWORK, detail = "Timeout")
        } catch (e: java.net.UnknownHostException) {
            throw SyncException(SyncError.NETWORK, detail = "Unknown host")
        } catch (e: IOException) {
            throw SyncException(SyncError.NETWORK, detail = e.message)
        } finally {
            connection.disconnect()
        }
    }

    private fun mapErrorStatus(status: Int, connection: HttpURLConnection): SyncException {
        // Read the server's error message for display, but never auth material.
        // Accept both a plain "error" field and FastAPI's string-valued "detail".
        val detail = runCatching {
            connection.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) }
                ?.takeIf { it.isNotBlank() }
                ?.let(::parseErrorDetail)
        }.getOrNull()
        return when (status) {
            HttpURLConnection.HTTP_UNAUTHORIZED, HttpURLConnection.HTTP_FORBIDDEN ->
                SyncException(SyncError.AUTH, status, detail)
            in 400..499 -> SyncException(SyncError.SERVER, status, detail)
            else -> SyncException(SyncError.SERVER, status, detail)
        }
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000

        // Loopback names where plain HTTP is tolerated for local development
        // (10.0.2.2 is the Android emulator's alias for the host machine). internal so the
        // debug network security config can be tested against this exact allowlist.
        internal val LOOPBACK_HOSTS = setOf("localhost", "127.0.0.1", "::1", "[::1]", "10.0.2.2")

        /**
         * Extracts a displayable server error message from an error response body.
         * Accepts {"error": "..."} and FastAPI's {"detail": "..."} when detail is a
         * plain string; structured detail lists and unparseable bodies yield null.
         */
        internal fun parseErrorDetail(body: String?): String? {
            if (body.isNullOrBlank()) return null
            val obj = runCatching { JSONObject(body) }.getOrNull() ?: return null
            obj.optString("error").takeIf { it.isNotEmpty() }?.let { return it }
            val detail = obj.opt("detail")
            if (detail is String && detail.isNotEmpty()) return detail
            return null
        }

        fun normalizeAndValidate(rawUrl: String): String {
            val trimmed = rawUrl.trim().trimEnd('/')
            if (trimmed.isEmpty()) throw SyncException(SyncError.INVALID_URL, detail = "Empty URL")
            val uri = try {
                URI(trimmed)
            } catch (e: Exception) {
                throw SyncException(SyncError.INVALID_URL, detail = "Unparseable URL")
            }
            val scheme = uri.scheme?.lowercase()
            val host = uri.host?.lowercase()
            if (scheme == null || host == null) {
                throw SyncException(SyncError.INVALID_URL, detail = "URL needs a scheme and host")
            }
            // No embedded credentials or suffixes that would silently change the endpoint.
            if (uri.userInfo != null || uri.rawQuery != null || uri.rawFragment != null) {
                throw SyncException(SyncError.INVALID_URL, detail = "URL must not contain user info, query or fragment")
            }
            val local = host in LOOPBACK_HOSTS
            if (scheme == "http" && !local) {
                throw SyncException(SyncError.INVALID_URL, detail = "HTTPS required for non-local servers")
            }
            if (scheme != "http" && scheme != "https") {
                throw SyncException(SyncError.INVALID_URL, detail = "Unsupported scheme")
            }
            return trimmed
        }
    }
}
