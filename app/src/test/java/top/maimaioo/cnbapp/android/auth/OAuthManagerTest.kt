package top.maimaioo.cnbapp.android.auth

import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.maimaioo.cnbapp.android.data.local.OAuthCredentialStore

class OAuthManagerTest {

    private val config = OAuthConfig(
        clientId = "public-client-id",
        webBaseUrl = "https://cnb.example",
    )

    @Test
    fun deviceAuthorizationRequestUsesClientIdAndNoSecret() = runBlocking {
        val store = MemoryCredentialStore()
        var capturedRequest: Request? = null
        val manager = OAuthManager(store, config, recordingClient { request, _ ->
            capturedRequest = request
            """
                {
                  "device_code":"device-value",
                  "user_code":"ABCD-EFGH",
                  "verification_uri":"https://cnb.example/device",
                  "verification_uri_complete":"https://cnb.example/device?user_code=ABCD-EFGH",
                  "expires_in":600,
                  "interval":5
                }
            """.trimIndent()
        })

        val authorization = manager.requestDeviceAuthorization(nowMillis = 10_000L)

        assertEquals("/oauth2/device/auth", capturedRequest!!.url.encodedPath)
        val form = capturedRequest!!.formParameters()
        assertEquals(config.clientId, form["client_id"])
        assertFalse(form.containsKey("client_secret"))
        assertNull(capturedRequest!!.header("Authorization"))
        assertEquals("ABCD-EFGH", authorization.userCode)
        assertEquals(610_000L, authorization.expiresAtMillis)
        assertEquals(5L, authorization.intervalSeconds)
    }

    @Test
    fun deviceAuthorizationRejectsInsecureVerificationUri() = runBlocking {
        val manager = OAuthManager(MemoryCredentialStore(), config, recordingClient { _, _ ->
            """
                {
                  "device_code":"device-value",
                  "user_code":"ABCD-EFGH",
                  "verification_uri":"http://cnb.example/device",
                  "verification_uri_complete":"http://cnb.example/device?user_code=ABCD-EFGH",
                  "expires_in":600
                }
            """.trimIndent()
        })

        try {
            manager.requestDeviceAuthorization()
            assertTrue("Expected insecure verification URI to be rejected", false)
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message.orEmpty().contains("HTTPS"))
        }
    }

    @Test
    fun pollingUsesRfc8628ParametersAndHandlesPendingAndSlowDown() = runBlocking {
        val store = MemoryCredentialStore()
        val requests = mutableListOf<Request>()
        var tokenAttempt = 0
        val manager = OAuthManager(store, config, recordingClient { request, _ ->
            requests += request
            tokenAttempt += 1
            when (tokenAttempt) {
                1 -> "{\"error\":\"authorization_pending\"}"
                2 -> "{\"error\":\"slow_down\"}"
                else -> "{\"access_token\":\"access-value\",\"refresh_token\":\"refresh-value\",\"expires_in\":3600}"
            }
        })
        val authorization = DeviceAuthorization(
            userCode = "ABCD-EFGH",
            verificationUri = "https://cnb.example/device",
            verificationUriComplete = "https://cnb.example/device?user_code=ABCD-EFGH",
            expiresAtMillis = 100_000L,
            intervalSeconds = 1L,
            deviceCode = "device-value",
        )
        var now = 0L
        val delays = mutableListOf<Long>()
        val statuses = mutableListOf<DeviceAuthorizationStatus>()

        val token = manager.pollForToken(
            authorization = authorization,
            nowMillis = { now },
            sleep = { delay ->
                delays += delay
                now += delay
            },
            onStatus = statuses::add,
        )

        assertEquals("access-value", token.accessToken)
        assertEquals(listOf(1_000L, 1_000L, 6_000L), delays)
        assertEquals(listOf(DeviceAuthorizationStatus.Pending, DeviceAuthorizationStatus.SlowDown), statuses)
        assertEquals(3, requests.size)
        requests.forEach { request ->
            assertEquals("/oauth2/token", request.url.encodedPath)
            val form = request.formParameters()
            assertEquals(OAuthManager.DEVICE_CODE_GRANT_TYPE, form["grant_type"])
            assertEquals("device-value", form["device_code"])
            assertEquals(config.clientId, form["client_id"])
            assertFalse(form.containsKey("client_secret"))
            assertNull(request.header("Authorization"))
        }
        assertEquals("access-value", store.accessToken)
        assertEquals("refresh-value", store.refreshToken)
    }

    @Test
    fun pollingPropagatesProviderErrorAndDescriptionWithoutExchangingSecret() = runBlocking {
        var capturedRequest: Request? = null
        val manager = OAuthManager(MemoryCredentialStore(), config, recordingClient { request, _ ->
            capturedRequest = request
            "{\"error\":\"access_denied\",\"error_description\":\"User cancelled\"}"
        })
        val authorization = DeviceAuthorization(
            userCode = "ABCD-EFGH",
            verificationUri = "https://cnb.example/device",
            verificationUriComplete = "https://cnb.example/device?user_code=ABCD-EFGH",
            expiresAtMillis = 10_000L,
            intervalSeconds = 1L,
            deviceCode = "device-value",
        )

        try {
            manager.pollForToken(authorization, nowMillis = { 0L }, sleep = {})
            assertTrue("Expected access_denied to be propagated", false)
        } catch (error: OAuthDeviceAuthorizationException) {
            assertEquals("access_denied", error.errorCode)
            assertEquals("User cancelled", error.description)
        }
        assertFalse(capturedRequest!!.formParameters().containsKey("client_secret"))
    }

    @Test
    fun refreshAndRevokeUseClientIdWithoutSecretAndLogoutClearsLocally() = runBlocking {
        val store = MemoryCredentialStore().apply {
            accessToken = "old-access"
            refreshToken = "old-refresh"
        }
        val requests = mutableListOf<Request>()
        val client = recordingClient { request, _ ->
            requests += request
            if (request.formParameters()["grant_type"] == "refresh_token") {
                "{\"access_token\":\"new-access\",\"refresh_token\":\"new-refresh\",\"expires_in\":3600}"
            } else {
                "{}"
            }
        }
        val manager = OAuthManager(store, config, client)

        assertEquals("new-access", manager.refreshToken()!!.accessToken)
        manager.revoke()

        assertEquals(3, requests.size)
        requests.forEach { request ->
            val form = request.formParameters()
            assertEquals(config.clientId, form["client_id"])
            assertFalse(form.containsKey("client_secret"))
            assertNull(request.header("Authorization"))
        }
        assertEquals("refresh_token", requests[0].formParameters()["grant_type"])
        assertEquals("access_token", requests[1].formParameters()["token_type_hint"])
        assertEquals("refresh_token", requests[2].formParameters()["token_type_hint"])
        assertNull(store.accessToken)
        assertNull(store.refreshToken)
    }

    private fun recordingClient(responseBody: (Request, Int) -> String): OkHttpClient {
        var count = 0
        return OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                count += 1
                val body = responseBody(request, count)
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(when {
                        request.url.encodedPath == "/oauth2/token" && body.contains("\"error\"") -> 400
                        else -> 200
                    })
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
    }

    private fun Request.formParameters(): Map<String, String> {
        val form = body as FormBody
        return (0 until form.size).associate { index ->
            form.name(index) to form.value(index)
        }
    }

    private class MemoryCredentialStore : OAuthCredentialStore {
        override var accessToken: String? = null
        override var refreshToken: String? = null
        override var expiresAtMillis: Long = 0L

        override fun clearCredentials() {
            accessToken = null
            refreshToken = null
            expiresAtMillis = 0L
        }

        override fun clear() = clearCredentials()
    }
}
