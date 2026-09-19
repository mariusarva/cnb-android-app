package top.maimaioo.cnbapp.android.auth

import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.maimaioo.cnbapp.android.data.local.OAuthCredentialStore
import top.maimaioo.cnbapp.android.data.local.PendingAuthorizationResult

class OAuthManagerTest {

    private val config = OAuthConfig(
        clientId = "public-client-id",
        webBaseUrl = "https://cnb.example",
    )

    @Test
    fun deviceAuthorizationRequestUsesPublicClientAndDeviceGrant() {
        var capturedRequest: Request? = null
        val manager = OAuthManager(
            MemoryCredentialStore(),
            config,
            recordingClient { request ->
                capturedRequest = request
                DEVICE_AUTHORIZATION_RESPONSE
            },
        )

        val authorization = manager.requestDeviceAuthorization()

        val request = capturedRequest!!
        assertEquals("POST", request.method)
        assertEquals("https://cnb.example/oauth2/device/auth", request.url.toString())
        val form = request.formParameters()
        assertEquals(config.clientId, form["client_id"])
        assertFalse(form.containsKey("client_secret"))
        assertNull(request.header("Authorization"))

        assertEquals("cnb_dc_device", authorization.deviceCode)
        assertEquals("KUcKWKpT", authorization.userCode)
        assertEquals("https://cnb.example/oauth2/device/verify", authorization.verificationUri)
        assertEquals(
            "https://cnb.example/oauth2/device/verify?user_code=KUcKWKpT",
            authorization.verificationUriComplete,
        )
        assertEquals(599L, authorization.expiresInSeconds)
        assertEquals(5L, authorization.intervalSeconds)
    }

    /** 缺失 verification_uri_complete 时应能兜底拼接，且 interval 缺省按 RFC 8628 取 5 秒。 */
    @Test
    fun deviceAuthorizationToleratesMissingOptionalFields() {
        val manager = OAuthManager(
            MemoryCredentialStore(),
            config,
            recordingClient {
                """
                {"device_code":"d","user_code":"abcd-efgh",
                 "verification_uri":"https://cnb.example/oauth2/device/verify","expires_in":300}
                """.trimIndent()
            },
        )

        val authorization = manager.requestDeviceAuthorization()

        assertEquals(
            "https://cnb.example/oauth2/device/verify?user_code=abcd-efgh",
            authorization.verificationUriComplete,
        )
        assertTrue(authorization.intervalSeconds > 0)
    }

    @Test
    fun deviceTokenPollingSendsDeviceCodeGrantWithoutSecret() {
        var capturedRequest: Request? = null
        val store = MemoryCredentialStore()
        val manager = OAuthManager(
            store,
            config,
            recordingClient { request ->
                capturedRequest = request
                """{"access_token":"access-value","refresh_token":"refresh-value","expires_in":28800}"""
            },
        )

        val result = manager.pollDeviceToken("cnb_dc_device")

        val request = capturedRequest!!
        assertEquals("https://cnb.example/oauth2/token", request.url.toString())
        val form = request.formParameters()
        assertEquals(OAuthManager.DEVICE_CODE_GRANT_TYPE, form["grant_type"])
        assertEquals("cnb_dc_device", form["device_code"])
        assertEquals(config.clientId, form["client_id"])
        assertFalse(form.containsKey("client_secret"))
        assertNull(request.header("Authorization"))

        val token = (result as DeviceTokenResult.Authorized).token
        assertEquals("access-value", token.accessToken)
        assertEquals("refresh-value", token.refreshToken)
    }

    /** 未授权时必须识别为 Pending 并继续轮询，而不是当成失败。 */
    @Test
    fun authorizationPendingKeepsPolling() {
        val manager = OAuthManager(
            MemoryCredentialStore(),
            config,
            recordingClient(
                """{"error":"authorization_pending","error_description":"still waiting"}""",
                statusCode = 400,
            ),
        )

        assertEquals(DeviceTokenResult.Pending, manager.pollDeviceToken("cnb_dc_device"))
    }

    @Test
    fun slowDownAccessDeniedAndExpiredAreClassified() {
        fun poll(payload: String, statusCode: Int = 400): DeviceTokenResult {
            val manager = OAuthManager(
                MemoryCredentialStore(),
                config,
                recordingClient(payload, statusCode),
            )
            return manager.pollDeviceToken("cnb_dc_device")
        }

        assertEquals(DeviceTokenResult.SlowDown, poll("""{"error":"slow_down"}"""))
        assertEquals(DeviceTokenResult.AccessDenied, poll("""{"error":"access_denied"}"""))
        assertEquals(DeviceTokenResult.Expired, poll("""{"error":"expired_token"}"""))
    }

    @Test
    fun unknownTokenErrorIsReportedAsFailure() {
        val manager = OAuthManager(
            MemoryCredentialStore(),
            config,
            recordingClient("""{"error":"server_error","error_description":"boom"}""", statusCode = 500),
        )

        val result = manager.pollDeviceToken("cnb_dc_device")
        assertTrue(result is DeviceTokenResult.Failed)
        assertEquals("server_error", (result as DeviceTokenResult.Failed).error)
    }

    @Test
    fun persistTokenStoresCredentialsAndExpiry() {
        val store = MemoryCredentialStore()
        val manager = OAuthManager(store, config, recordingClient { "{}" })

        manager.persistToken(
            TokenResponse(
                accessToken = "access-value",
                refreshToken = "refresh-value",
                expiresIn = 3600,
                tokenType = "bearer",
                scope = "",
            ),
        )

        assertEquals("access-value", store.accessToken)
        assertEquals("refresh-value", store.refreshToken)
        assertTrue(store.expiresAtMillis > System.currentTimeMillis())
    }

    @Test
    fun refreshAndRevokeUseClientIdWithoutSecretAndLogoutClearsLocally() = runBlocking {
        val store = MemoryCredentialStore().apply {
            accessToken = "old-access"
            refreshToken = "old-refresh"
        }
        val requests = mutableListOf<Request>()
        val client = recordingClient { request ->
            requests += request
            if (request.formParameters()["grant_type"] == "refresh_token") {
                """{"access_token":"new-access","refresh_token":"new-refresh","expires_in":3600}"""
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

    @Test
    fun failedRefreshDoesNotRetainInvalidCredentials() {
        val store = MemoryCredentialStore().apply {
            accessToken = "expired-access"
            refreshToken = "invalid-refresh"
        }
        val unauthorizedManager = OAuthManager(
            store,
            config,
            recordingClient("{}", statusCode = 401),
        )

        assertNull(unauthorizedManager.refreshTokenBlocking())
        assertNull(store.accessToken)
        assertNull(store.refreshToken)
    }

    /** 占位符 client_id 必须在构造时就失败，避免打包出登录不了的 APK。 */
    @Test
    fun placeholderClientIdIsRejectedAtConstructionTime() {
        val manager = runCatching {
            OAuthManager(
                MemoryCredentialStore(),
                OAuthConfig(clientId = PLACEHOLDER_CLIENT_ID, webBaseUrl = config.webBaseUrl),
                recordingClient { "{}" },
            )
        }

        assertTrue(manager.exceptionOrNull() is OAuthConfigurationException)
    }

    private fun recordingClient(
        responseBody: String,
        statusCode: Int = 200,
    ): OkHttpClient = fakeClient({ responseBody }, statusCode)

    private fun recordingClient(
        responseBody: (Request) -> String,
    ): OkHttpClient = fakeClient(responseBody, 200)

    private fun fakeClient(
        responseBody: (Request) -> String,
        statusCode: Int,
    ): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(statusCode)
                    .message("response")
                    .body(responseBody(request).toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

    private fun Request.formParameters(): Map<String, String> {
        val form = body as FormBody
        return (0 until form.size).associate { index ->
            form.name(index) to form.value(index)
        }
    }

    private companion object {
        val DEVICE_AUTHORIZATION_RESPONSE = """
            {"device_code":"cnb_dc_device","user_code":"KUcKWKpT",
             "verification_uri":"https://cnb.example/oauth2/device/verify",
             "verification_uri_complete":"https://cnb.example/oauth2/device/verify?user_code=KUcKWKpT",
             "expires_in":599,"interval":5}
        """.trimIndent()
    }

    private class MemoryCredentialStore : OAuthCredentialStore {
        override var accessToken: String? = null
        override var refreshToken: String? = null
        override var expiresAtMillis: Long = 0L

        override fun savePendingAuthorization(state: String, verifier: String, createdAtMillis: Long) = Unit

        override fun consumePendingAuthorization(
            state: String,
            nowMillis: Long,
            maxAgeMillis: Long,
        ): PendingAuthorizationResult =
            PendingAuthorizationResult.Rejected(PendingAuthorizationResult.Reason.NO_PENDING_REQUEST)

        override fun clearPendingAuthorization() = Unit

        override fun clearCredentials() {
            accessToken = null
            refreshToken = null
            expiresAtMillis = 0L
        }

        override fun clear() {
            clearPendingAuthorization()
            clearCredentials()
        }
    }
}
