package top.maimaioo.cnbapp.android.auth

import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.maimaioo.cnbapp.android.data.local.OAuthCredentialStore
import top.maimaioo.cnbapp.android.data.local.PendingAuthorizationResult
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

class OAuthManagerTest {

    private val config = OAuthConfig(
        clientId = "public-client-id",
        redirectUri = "top.maimaioo.cnbapp.android://oauth/callback",
        webBaseUrl = "https://cnb.example",
    )

    @Test
    fun pkceVerifierChallengeAndAuthorizationUrlUseS256() {
        val verifier = OAuthManager.generateCodeVerifier()
        val challenge = OAuthManager.generateCodeChallenge(verifier)
        val expectedChallenge = MessageDigest.getInstance("SHA-256")
            .digest(verifier.toByteArray(StandardCharsets.US_ASCII))
            .let { okio.ByteString.of(*it).base64Url().trimEnd('=') }

        assertTrue(verifier.matches(Regex("[A-Za-z0-9_-]{43}")))
        assertEquals(expectedChallenge, challenge)
        assertNotEquals(verifier, OAuthManager.generateCodeVerifier())

        val manager = OAuthManager(MemoryCredentialStore(), config)
        val url = manager.buildAuthorizationUrl("state value", challenge).toHttpUrl()
        assertEquals("code", url.queryParameter("response_type"))
        assertEquals(config.clientId, url.queryParameter("client_id"))
        assertEquals(config.redirectUri, url.queryParameter("redirect_uri"))
        assertEquals("state value", url.queryParameter("state"))
        assertEquals(challenge, url.queryParameter("code_challenge"))
        assertEquals("S256", url.queryParameter("code_challenge_method"))
    }

    @Test
    fun authorizationStateIsPersistedThenConsumedOnce() {
        val store = MemoryCredentialStore()
        val manager = OAuthManager(store, config)
        val now = 10_000L
        val url = manager.beginAuthorization(now).toHttpUrl()
        val state = url.queryParameter("state")!!
        val verifier = store.pendingVerifier
        assertNotNull(verifier)

        val callback = "${config.redirectUri}?code=auth-code&state=$state"
        val result = manager.validateCallback(callback, now + 1)
        assertEquals(OAuthCallbackResult.AuthorizationCode("auth-code", verifier!!), result)
        assertNull(store.pendingVerifier)
        assertEquals(
            OAuthCallbackResult.Rejected(OAuthCallbackResult.Reason.REPLAYED_OR_MISSING_STATE),
            manager.validateCallback(callback, now + 2),
        )
    }

    @Test
    fun missingMismatchedAndExpiredStateAreRejectedWithoutExchangingCode() {
        val store = MemoryCredentialStore()
        val manager = OAuthManager(store, config)
        val now = 20_000L
        val url = manager.beginAuthorization(now).toHttpUrl()
        val state = url.queryParameter("state")!!
        val savedVerifier = store.pendingVerifier

        assertEquals(
            OAuthCallbackResult.Rejected(OAuthCallbackResult.Reason.MISSING_STATE),
            manager.validateCallback("${config.redirectUri}?code=auth-code", now + 1),
        )
        assertEquals(
            OAuthCallbackResult.Rejected(OAuthCallbackResult.Reason.STATE_MISMATCH),
            manager.validateCallback("${config.redirectUri}?code=auth-code&state=other", now + 1),
        )
        assertEquals(savedVerifier, store.pendingVerifier)

        assertEquals(
            OAuthCallbackResult.Rejected(OAuthCallbackResult.Reason.EXPIRED_STATE),
            manager.validateCallback(
                "${config.redirectUri}?code=auth-code&state=$state",
                now + OAuthManager.AUTHORIZATION_TTL_MILLIS + 1,
            ),
        )
        assertNull(store.pendingVerifier)
    }

    @Test
    fun callbackMustMatchConfiguredSchemeHostAndPath() {
        val store = MemoryCredentialStore()
        val manager = OAuthManager(store, config)
        manager.beginAuthorization(30_000L)

        assertEquals(
            OAuthCallbackResult.Ignored,
            manager.validateCallback("top.maimaioo.cnbapp://oauth/callback?code=x&state=y", 30_001L),
        )
        assertEquals(
            OAuthCallbackResult.Ignored,
            manager.validateCallback("${config.redirectUri}/extra?code=x&state=y", 30_001L),
        )
        assertNotNull(store.pendingVerifier)
    }

    @Test
    fun providerErrorAndDescriptionAreParsedAndStateIsConsumed() {
        val store = MemoryCredentialStore()
        val manager = OAuthManager(store, config)
        val url = manager.beginAuthorization(40_000L).toHttpUrl()
        val state = url.queryParameter("state")!!

        assertEquals(
            OAuthCallbackResult.Cancelled,
            manager.validateCallback(
                "${config.redirectUri}?error=access_denied&error_description=User%20cancelled&state=$state",
                40_001L,
            ),
        )
        assertNull(store.pendingVerifier)

        val secondUrl = manager.beginAuthorization(41_000L).toHttpUrl()
        val secondState = secondUrl.queryParameter("state")!!
        assertEquals(
            OAuthCallbackResult.ProviderError("server_error", "Try again later"),
            manager.validateCallback(
                "${config.redirectUri}?error=server_error&error_description=Try%20again%20later&state=$secondState",
                41_001L,
            ),
        )
    }

    @Test
    fun authorizationCodeRequestUsesPublicClientAndContainsNoSecret() = runBlocking {
        val store = MemoryCredentialStore()
        var capturedRequest: Request? = null
        val client = recordingClient { request ->
            capturedRequest = request
            """{"access_token":"access-value","refresh_token":"refresh-value","expires_in":3600,"token_type":"bearer"}"""
        }
        val manager = OAuthManager(store, config, client)

        manager.exchangeCode("auth-code", "verifier-value")

        val request = capturedRequest!!
        val form = request.formParameters()
        assertEquals("authorization_code", form["grant_type"])
        assertEquals(config.clientId, form["client_id"])
        assertEquals("auth-code", form["code"])
        assertEquals(config.redirectUri, form["redirect_uri"])
        assertEquals("verifier-value", form["code_verifier"])
        assertFalse(form.containsKey("client_secret"))
        assertNull(request.header("Authorization"))
        assertEquals("access-value", store.accessToken)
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
        val unauthorizedClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(401)
                    .message("Unauthorized")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val unauthorizedManager = OAuthManager(store, config, unauthorizedClient)

        assertNull(unauthorizedManager.refreshTokenBlocking())
        assertNull(store.accessToken)
        assertNull(store.refreshToken)
    }

    private fun recordingClient(responseBody: (Request) -> String): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val body = responseBody(request)
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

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

        private var pendingState: String? = null
        var pendingVerifier: String? = null
            private set
        private var pendingCreatedAt: Long = 0L

        override fun savePendingAuthorization(state: String, verifier: String, createdAtMillis: Long) {
            pendingState = state
            pendingVerifier = verifier
            pendingCreatedAt = createdAtMillis
        }

        override fun consumePendingAuthorization(
            state: String,
            nowMillis: Long,
            maxAgeMillis: Long,
        ): PendingAuthorizationResult {
            val savedState = pendingState
            val verifier = pendingVerifier
            if (savedState.isNullOrBlank() || verifier.isNullOrBlank()) {
                return PendingAuthorizationResult.Rejected(PendingAuthorizationResult.Reason.NO_PENDING_REQUEST)
            }
            val age = nowMillis - pendingCreatedAt
            if (age < 0L || age > maxAgeMillis) {
                clearPendingAuthorization()
                return PendingAuthorizationResult.Rejected(PendingAuthorizationResult.Reason.EXPIRED)
            }
            if (!MessageDigest.isEqual(savedState.toByteArray(), state.toByteArray())) {
                return PendingAuthorizationResult.Rejected(PendingAuthorizationResult.Reason.STATE_MISMATCH)
            }
            clearPendingAuthorization()
            return PendingAuthorizationResult.Accepted(verifier)
        }

        override fun clearPendingAuthorization() {
            pendingState = null
            pendingVerifier = null
            pendingCreatedAt = 0L
        }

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
