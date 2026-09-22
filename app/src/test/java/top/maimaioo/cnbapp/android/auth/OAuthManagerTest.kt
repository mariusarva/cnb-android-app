package top.maimaioo.cnbapp.android.auth

import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.maimaioo.cnbapp.android.AppIdentity
import top.maimaioo.cnbapp.android.data.local.OAuthCredentialStore

class OAuthManagerTest {

    private val publicConfig = OAuthConfig(
        mode = OAuthMode.PUBLIC_CLIENT,
        clientId = "public-client-id",
        webBaseUrl = "https://cnb.example",
    )
    private val brokerConfig = OAuthConfig(
        mode = OAuthMode.BROKER,
        authServiceBaseUrl = "https://auth.example/",
    )

    @Test
    fun publicDeviceAuthorizationUsesOnlyPublicClientId() {
        var captured: Request? = null
        val manager = OAuthManager(
            MemoryCredentialStore(),
            publicConfig,
            recordingClient { request ->
                captured = request
                StubResponse(200, PUBLIC_DEVICE_RESPONSE)
            },
        )

        val authorization = manager.requestDeviceAuthorization()
        val request = captured!!
        val form = request.formParameters()
        assertEquals("https://cnb.example/oauth2/device/auth", request.url.toString())
        assertEquals("public-client-id", form["client_id"])
        assertFalse(form.containsKey("client_secret"))
        assertNull(request.header("Authorization"))
        assertEquals("cnb_dc_device", authorization.deviceCode)
        assertEquals("KUcKWKpT", authorization.userCode)
    }

    @Test
    fun brokerDeviceAuthorizationUsesHeadersAndNeverReceivesClientIdOrDeviceCode() {
        var captured: Request? = null
        val manager = OAuthManager(
            MemoryCredentialStore(),
            brokerConfig,
            recordingClient { request ->
                captured = request
                StubResponse(201, BROKER_DEVICE_RESPONSE)
            },
            FixedInstallationId("installation-123456789"),
        )

        val authorization = manager.requestDeviceAuthorization()
        val request = captured!!
        assertEquals("https://auth.example/v1/oauth/cnb/device-authorizations", request.url.toString())
        assertEquals(AppIdentity.cnbAppId, request.header("X-App-ID"))
        assertEquals("installation-123456789", request.header("X-Installation-ID"))
        assertEquals("{}", request.bodyText())
        assertFalse(request.bodyText().contains("client_id"))
        assertFalse(request.bodyText().contains("client_secret"))
        assertNull(authorization.deviceCode)
        assertEquals("KUcKWpBroker", authorization.userCode)
    }

    @Test
    fun publicTokenPollingUsesDeviceGrantWithoutSecret() {
        var captured: Request? = null
        val manager = OAuthManager(
            MemoryCredentialStore(),
            publicConfig,
            recordingClient { request ->
                captured = request
                if (request.url.encodedPath.endsWith("device/auth")) {
                    StubResponse(200, PUBLIC_DEVICE_RESPONSE)
                } else {
                    StubResponse(200, TOKEN_RESPONSE)
                }
            },
        )
        val authorization = manager.requestDeviceAuthorization()
        val result = manager.pollDeviceToken(authorization)

        val form = captured!!.formParameters()
        assertEquals("https://cnb.example/oauth2/token", captured!!.url.toString())
        assertEquals(OAuthManager.DEVICE_CODE_GRANT_TYPE, form["grant_type"])
        assertEquals("cnb_dc_device", form["device_code"])
        assertEquals("public-client-id", form["client_id"])
        assertFalse(form.containsKey("client_secret"))
        assertNull(captured!!.header("Authorization"))
        assertEquals("access-value", (result as DeviceTokenResult.Authorized).token.accessToken)
    }

    @Test
    fun brokerPollUsesPollTokenAndRespectsRetryAfter() {
        val requests = mutableListOf<Request>()
        val manager = OAuthManager(
            MemoryCredentialStore(),
            brokerConfig,
            recordingClient { request ->
                requests += request
                if (request.url.encodedPath.endsWith("device-authorizations")) {
                    StubResponse(201, BROKER_DEVICE_RESPONSE)
                } else {
                    StubResponse(202, "{\"status\":\"pending\",\"interval\":5}", "Retry-After" to "11")
                }
            },
            FixedInstallationId("installation-123456789"),
        )
        val authorization = manager.requestDeviceAuthorization()
        val result = manager.pollDeviceToken(authorization)

        assertEquals(DeviceTokenResult.Pending(11L), result)
        assertEquals("Bearer broker-poll-token", requests[1].header("Authorization"))
        assertFalse(requests[1].bodyText().contains("device_code"))
    }

    @Test
    fun brokerPollAuthorizedParsesNestedTokenAndDoesNotExposeDeviceCode() {
        val manager = OAuthManager(
            MemoryCredentialStore(),
            brokerConfig,
            recordingClient { request ->
                if (request.url.encodedPath.endsWith("device-authorizations")) {
                    StubResponse(201, BROKER_DEVICE_RESPONSE)
                } else {
                    StubResponse(200, "{\"status\":\"authorized\",\"token\":$TOKEN_RESPONSE}")
                }
            },
            FixedInstallationId("installation-123456789"),
        )
        val authorization = manager.requestDeviceAuthorization()
        val result = manager.pollDeviceToken(authorization)

        assertEquals("access-value", (result as DeviceTokenResult.Authorized).token.accessToken)
        assertNull(authorization.deviceCode)
    }

    @Test
    fun brokerPollMapsDeniedExpiredAndMissingSessionsToTerminalStates() {
        fun poll(statusCode: Int, body: String): DeviceTokenResult {
            val manager = OAuthManager(
                MemoryCredentialStore(),
                brokerConfig,
                recordingClient { request ->
                    if (request.url.encodedPath.endsWith("device-authorizations")) {
                        StubResponse(201, BROKER_DEVICE_RESPONSE)
                    } else {
                        StubResponse(statusCode, body)
                    }
                },
                FixedInstallationId("installation-123456789"),
            )
            return manager.pollDeviceToken(manager.requestDeviceAuthorization())
        }

        assertEquals(DeviceTokenResult.AccessDenied, poll(403, "{}"))
        assertEquals(DeviceTokenResult.Expired, poll(404, "{}"))
        assertEquals(DeviceTokenResult.Expired, poll(410, "{}"))
    }

    @Test
    fun publicPollClassifiesPendingSlowDownDeniedExpiredAndRateLimit() {
        fun poll(code: Int, body: String, header: Pair<String, String>? = null): DeviceTokenResult {
            val manager = OAuthManager(
                MemoryCredentialStore(),
                publicConfig,
                recordingClient { request ->
                    if (request.url.encodedPath.endsWith("device/auth")) {
                        StubResponse(200, PUBLIC_DEVICE_RESPONSE)
                    } else {
                        StubResponse(code, body, header)
                    }
                },
            )
            return manager.pollDeviceToken(manager.requestDeviceAuthorization())
        }

        assertEquals(DeviceTokenResult.Pending(), poll(400, "{\"error\":\"authorization_pending\"}"))
        assertEquals(
            DeviceTokenResult.Pending(7),
            poll(400, "{\"error\":\"authorization_pending\"}", "Retry-After" to "7"),
        )
        assertEquals(DeviceTokenResult.SlowDown(), poll(400, "{\"error\":\"slow_down\"}"))
        assertEquals(
            DeviceTokenResult.SlowDown(8),
            poll(400, "{\"error\":\"slow_down\"}", "Retry-After" to "8"),
        )
        assertEquals(DeviceTokenResult.AccessDenied, poll(400, "{\"error\":\"access_denied\"}"))
        assertEquals(DeviceTokenResult.Expired, poll(400, "{\"error\":\"expired_token\"}"))
        assertEquals(
            DeviceTokenResult.Pending(9),
            poll(429, "{\"error\":\"rate_limited\"}", "Retry-After" to "9"),
        )
        assertEquals(
            DeviceTokenResult.Pending(5),
            poll(429, "{\"error\":\"rate_limited\"}"),
        )
    }

    @Test
    fun publicPollUsesUnknownErrorCodeWhenResponseOmitsError() {
        val manager = OAuthManager(
            MemoryCredentialStore(),
            publicConfig,
            recordingClient { request ->
                if (request.url.encodedPath.endsWith("device/auth")) {
                    StubResponse(200, PUBLIC_DEVICE_RESPONSE)
                } else {
                    StubResponse(500, "{}")
                }
            },
        )

        val result = manager.pollDeviceToken(manager.requestDeviceAuthorization())

        assertEquals(DeviceTokenResult.Failed("unknown", 500), result)
    }

    @Test
    fun publicRevokeUsesClientIdWithoutSecret() = runBlocking {
        val store = MemoryCredentialStore().apply { accessToken = "access-value" }
        var captured: Request? = null
        val manager = OAuthManager(
            store,
            publicConfig,
            recordingClient { request ->
                captured = request
                StubResponse(204, "")
            },
        )

        manager.revoke()

        val form = captured!!.formParameters()
        assertEquals("https://cnb.example/oauth2/revoke", captured!!.url.toString())
        assertEquals("public-client-id", form["client_id"])
        assertEquals("access-value", form["token"])
        assertFalse(form.containsKey("client_secret"))
        assertNull(captured!!.header("Authorization"))
    }

    @Test
    fun refreshRotationKeepsOldRefreshTokenWhenResponseOmitsReplacement() = runBlocking {
        val store = MemoryCredentialStore().apply { refreshToken = "old-refresh" }
        val manager = OAuthManager(
            store,
            publicConfig,
            recordingClient { request ->
                assertEquals("refresh_token", request.formParameters()["grant_type"])
                StubResponse(200, "{\"access_token\":\"new-access\",\"expires_in\":3600}")
            },
        )

        manager.refreshToken()
        assertEquals("new-access", store.accessToken)
        assertEquals("old-refresh", store.refreshToken)
    }

    @Test
    fun invalidRefreshClearsLocalCredentials() {
        val store = MemoryCredentialStore().apply {
            accessToken = "expired-access"
            refreshToken = "invalid-refresh"
        }
        val manager = OAuthManager(
            store,
            publicConfig,
            recordingClient { StubResponse(400, "{\"error\":\"invalid_grant\"}") },
        )

        assertNull(manager.refreshTokenBlocking())
        assertNull(store.accessToken)
        assertNull(store.refreshToken)
    }

    @Test
    fun refreshAndRevokeDoNotSendSecretOrBasicCredentials() = runBlocking {
        val store = MemoryCredentialStore().apply {
            accessToken = "old-access"
            refreshToken = "old-refresh"
        }
        val requests = mutableListOf<Request>()
        val manager = OAuthManager(
            store,
            brokerConfig,
            recordingClient { request ->
                requests += request
                if (request.url.encodedPath.endsWith("refresh")) {
                    StubResponse(200, TOKEN_RESPONSE)
                } else {
                    StubResponse(200, "")
                }
            },
            FixedInstallationId("installation-123456789"),
        )

        manager.refreshToken()
        manager.revoke()

        assertEquals(3, requests.size)
        requests.forEach { request ->
            assertNull(request.header("Authorization"))
            assertEquals(AppIdentity.cnbAppId, request.header("X-App-ID"))
            assertFalse(request.bodyText().contains("client_id"))
            assertFalse(request.bodyText().contains("client_secret"))
        }
        assertNull(store.accessToken)
        assertNull(store.refreshToken)
    }

    @Test
    fun invalidClientDisablesPublicProviderWithoutSecretFallback() {
        val manager = OAuthManager(
            MemoryCredentialStore(),
            publicConfig,
            recordingClient { StubResponse(401, "{\"error\":\"invalid_client\",\"error_description\":\"hidden\"}") },
        )

        val first = runCatching { manager.requestDeviceAuthorization() }.exceptionOrNull()
        assertTrue(first is OAuthHttpException)
        val second = runCatching { manager.requestDeviceAuthorization() }.exceptionOrNull()
        assertTrue(second is OAuthConfigurationException)
    }

    @Test
    fun brokerDoesNotRequireClientId() {
        val manager = OAuthManager(
            MemoryCredentialStore(),
            brokerConfig,
            recordingClient { StubResponse(201, BROKER_DEVICE_RESPONSE) },
            FixedInstallationId("installation-123456789"),
        )
        assertEquals(OAuthMode.BROKER, manager.mode)
        assertNull(manager.requestDeviceAuthorization().deviceCode)
    }

    @Test
    fun installationIdGeneratorProducesValidRandomIds() {
        val first = InstallationIdGenerator.generate()
        val second = InstallationIdGenerator.generate()

        assertTrue(InstallationIdGenerator.isValid(first))
        assertTrue(InstallationIdGenerator.isValid(second))
        assertTrue(first.length in 16..128)
        assertTrue(first != second)
    }

    private fun recordingClient(handler: (Request) -> StubResponse): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val stub = handler(request)
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(stub.code)
                    .message("response")
                    .headers(
                        okhttp3.Headers.Builder().apply {
                            stub.header?.let { add(it.first, it.second) }
                        }.build(),
                    )
                    .body(stub.body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

    private data class StubResponse(
        val code: Int,
        val body: String,
        val header: Pair<String, String>? = null,
    )

    private fun Request.formParameters(): Map<String, String> {
        val form = body as FormBody
        return (0 until form.size).associate { index -> form.name(index) to form.value(index) }
    }

    private fun Request.bodyText(): String {
        val buffer = Buffer()
        body?.writeTo(buffer)
        return buffer.readUtf8()
    }

    private class FixedInstallationId(private val value: String) : InstallationIdProvider {
        override fun getOrCreate(): String = value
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

    private companion object {
        val PUBLIC_DEVICE_RESPONSE = """
            {"device_code":"cnb_dc_device","user_code":"KUcKWKpT",
             "verification_uri":"https://cnb.example/oauth2/device/verify",
             "verification_uri_complete":"https://cnb.example/oauth2/device/verify?user_code=KUcKWKpT",
             "expires_in":599,"interval":5}
        """.trimIndent()

        val BROKER_DEVICE_RESPONSE = """
            {"id":"broker-session-12345678901234567890","poll_token":"broker-poll-token",
             "user_code":"KUcKWpBroker","verification_uri":"https://cnb.example/oauth2/device/verify",
             "verification_uri_complete":"https://cnb.example/oauth2/device/verify?user_code=KUcKWpBroker",
             "expires_in":600,"interval":5}
        """.trimIndent()

        const val TOKEN_RESPONSE = """
            {"access_token":"access-value","refresh_token":"new-refresh","expires_in":28800,"token_type":"bearer"}
        """
    }
}
