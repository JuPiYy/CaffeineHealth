package com.uc.caffeine.sync

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

/** HTTPS is enforced for non-local server URLs; plain HTTP only for loopback development. */
class SyncHttpClientValidationTest {

    private fun expectInvalid(url: String) {
        try {
            SyncHttpClient.normalizeAndValidate(url)
            fail("Expected SyncException for '$url'")
        } catch (e: SyncException) {
            assertEquals(SyncError.INVALID_URL, e.kind)
        }
    }

    @Test
    fun httpsUrlIsAcceptedAndNormalized() {
        assertEquals("https://sync.example.com", SyncHttpClient.normalizeAndValidate(" https://sync.example.com/ "))
        assertEquals("https://sync.example.com:8443", SyncHttpClient.normalizeAndValidate("https://sync.example.com:8443"))
    }

    @Test
    fun loopbackHttpIsAcceptedForLocalDevelopment() {
        assertEquals("http://localhost:8080", SyncHttpClient.normalizeAndValidate("http://localhost:8080"))
        assertEquals("http://127.0.0.1:8080", SyncHttpClient.normalizeAndValidate("http://127.0.0.1:8080/"))
        assertEquals("http://10.0.2.2:8080", SyncHttpClient.normalizeAndValidate("http://10.0.2.2:8080"))
    }

    @Test
    fun plainHttpForRemoteHostsIsRejected() {
        expectInvalid("http://sync.example.com")
        expectInvalid("http://192.168.1.10:8080")
    }

    @Test
    fun nonHttpSchemesAreRejected() {
        expectInvalid("ftp://sync.example.com")
        expectInvalid("ws://sync.example.com")
    }

    @Test
    fun malformedUrlsAreRejected() {
        expectInvalid("")
        expectInvalid("   ")
        expectInvalid("not-a-url")
        expectInvalid("https://")
    }

    @Test
    fun urlsWithUserInfoQueryOrFragmentAreRejected() {
        // Embedded credentials or suffixes would silently change the endpoint or leak secrets.
        expectInvalid("https://user:pass@sync.example.com")
        expectInvalid("https://sync.example.com?token=abc")
        expectInvalid("https://sync.example.com#fragment")
    }

    @Test
    fun errorDetailAcceptsErrorFieldAndStringDetail() {
        assertEquals("msg", SyncHttpClient.parseErrorDetail("{\"error\":\"msg\"}"))
        assertEquals("fastapi msg", SyncHttpClient.parseErrorDetail("{\"detail\":\"fastapi msg\"}"))
        // "error" wins when both are present.
        assertEquals("msg", SyncHttpClient.parseErrorDetail("{\"error\":\"msg\",\"detail\":\"other\"}"))
    }

    @Test
    fun errorDetailRejectsStructuredOrBrokenBodies() {
        // FastAPI validation errors carry a detail LIST — not displayable as a message.
        assertNull(SyncHttpClient.parseErrorDetail("{\"detail\":[{\"loc\":[\"body\"],\"msg\":\"x\"}]}"))
        assertNull(SyncHttpClient.parseErrorDetail("not json"))
        assertNull(SyncHttpClient.parseErrorDetail(null))
        assertNull(SyncHttpClient.parseErrorDetail(""))
        assertNull(SyncHttpClient.parseErrorDetail("{\"detail\":\"\"}"))
    }

    @Test
    fun parseAuthRequiresTokenAndUserId() {
        val client = SyncHttpClient("https://sync.example.com")
        val ok = client.parseAuth(JSONObject().put("token", "t").put("userId", "u"))
        assertEquals("t", ok.token)
        assertEquals("u", ok.userId)

        try {
            client.parseAuth(JSONObject().put("token", "t"))
            fail("Expected SyncException for missing userId")
        } catch (e: SyncException) {
            assertEquals(SyncError.INVALID_RESPONSE, e.kind)
        }
        try {
            client.parseAuth(JSONObject().put("userId", "u"))
            fail("Expected SyncException for missing token")
        } catch (e: SyncException) {
            assertEquals(SyncError.INVALID_RESPONSE, e.kind)
        }
        try {
            client.parseAuth(JSONObject().put("token", "").put("userId", ""))
            fail("Expected SyncException for empty token/userId")
        } catch (e: SyncException) {
            assertEquals(SyncError.INVALID_RESPONSE, e.kind)
        }
    }
}
