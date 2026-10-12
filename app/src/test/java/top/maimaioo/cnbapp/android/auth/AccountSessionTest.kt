package top.maimaioo.cnbapp.android.auth

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import top.maimaioo.cnbapp.android.data.local.AccountSessionStore
import top.maimaioo.cnbapp.android.data.local.OAuthCredentialStore

/** 对应开发协议 v1，验证部分成功、凭据轮换与账号生命周期隔离。 */
class AccountSessionTest {
    @Test
    fun absentAndMalformedAccountFieldsPreserveValidCnbToken() {
        val absent = OAuthPayloads.parseToken(CNB_TOKEN)
        assertTrue(absent.accountSessionDelivery is AccountSessionDelivery.Unsupported)
        for (payload in listOf("null", "{}", "[]", "{\"token\":\"session\",\"expires_in\":0}")) {
            val parsed = OAuthPayloads.parseToken(CNB_TOKEN.dropLast(1) + ",\"account_session\":$payload}")
            assertEquals("access-new", parsed.accessToken)
            assertEquals("refresh-new", parsed.refreshToken)
            assertTrue(parsed.accountSessionDelivery is AccountSessionDelivery.Failed)
        }
    }

    @Test
    fun brokerPollReadsAccountSessionBesideNestedCnbToken() {
        val manager = manager(client = client { request ->
            if (request.url.encodedPath.endsWith("poll")) {
                Stub(200, "{\"status\":\"authorized\",\"token\":$CNB_TOKEN,\"account_session\":$SESSION}")
            } else Stub(201, DEVICE)
        })
        val result = manager.pollDeviceToken(manager.requestDeviceAuthorization()) as DeviceTokenResult.Authorized
        manager.persistToken(result.token)
        val session = runBlocking { manager.requireAccountSession() }
        assertEquals("account-session", session.token)
        assertFalse(session.toString().contains(session.token))
        assertFalse(result.token.toString().contains(result.token.accessToken))
    }

    @Test
    fun partialSuccessPersistsRotatedCnbCredentialsBeforeProfileFailure() = runBlocking {
        val credentials = MemoryCredentials()
        val manager = manager(credentials, client = client {
            Stub(200, CNB_TOKEN.dropLast(1) + ",\"account_session\":null,\"account_session_error\":{\"error\":\"account_profile_required\"}}")
        })
        val version = manager.accountGeneration.value
        assertNotNull(manager.refreshToken())
        assertEquals("access-new", credentials.accessToken)
        assertEquals("refresh-new", credentials.refreshToken)
        assertEquals(version, manager.accountGeneration.value)
        assertTrue(runCatching { manager.requireAccountSession() }.exceptionOrNull() is AccountSessionException.ProfileRequired)
    }

    @Test
    fun sessionExpiryIsServerTtlBoundedByCnbExpiry() = runBlocking {
        var now = 1_000_000L
        val sessions = MemorySessions()
        val manager = manager(sessions = sessions, clock = { now })
        manager.persistToken(token(sessionTtl = 7_200L, cnbTtl = 900L))
        assertEquals(now + 900_000L, manager.requireAccountSession().expiresAtMillis)
        val generation = manager.accountGeneration.value
        now += 100L
        manager.persistToken(token(sessionTtl = 12L))
        assertEquals(now + 12_000L, manager.requireAccountSession().expiresAtMillis)
        assertEquals(generation + 1L, manager.accountGeneration.value)
    }

    @Test
    fun expiredSessionRestoresThroughRefreshAndKeepsAccountGeneration() = runBlocking {
        var now = 1_000_000L
        val calls = AtomicInteger()
        val manager = manager(clock = { now }, client = client {
            calls.incrementAndGet()
            Stub(200, CNB_WITH_SESSION)
        })
        manager.persistToken(token(sessionTtl = 1L))
        val generation = manager.accountGeneration.value
        now += 1_001L
        assertEquals("account-session", manager.requireAccountSession().token)
        assertEquals(1, calls.get())
        assertEquals(generation, manager.accountGeneration.value)
    }

    @Test
    fun accountStorageFailureDoesNotLoseSuccessfulRotatedRefresh() = runBlocking {
        val credentials = MemoryCredentials()
        val sessions = MemorySessions().apply { failSave = true }
        val manager = manager(credentials, sessions, client = client { Stub(200, CNB_WITH_SESSION) })
        assertNotNull(manager.refreshToken())
        assertEquals("refresh-new", credentials.refreshToken)
        assertTrue(runCatching { manager.requireAccountSession() }.exceptionOrNull() is AccountSessionException.Unavailable)
    }

    @Test
    fun matchingStoredSessionSurvivesRestartWithoutRefresh() = runBlocking {
        val credentials = MemoryCredentials()
        val sessions = MemorySessions()
        manager(credentials, sessions).persistToken(token())
        val restored = manager(credentials, sessions, client = client { error("Bound session must reuse storage") })
        assertEquals("account-session", restored.requireAccountSession().token)
        assertNotNull(sessions.session?.credentialBinding)
        assertFalse(sessions.session!!.credentialBinding!!.contains("access-new"))
    }

    @Test
    fun unboundLegacyStoredSessionRecoversInsteadOfBecomingUnsupported() = runBlocking {
        val sessions = MemorySessions().apply { session = StoredAccountSession("legacy-session", Long.MAX_VALUE) }
        val calls = AtomicInteger()
        val restored = manager(sessions = sessions, client = client {
            calls.incrementAndGet()
            Stub(200, CNB_WITH_SESSION)
        })
        assertEquals("account-session", restored.requireAccountSession().token)
        assertEquals(1, calls.get())
    }

    @Test
    fun restartRejectsOldAccountSessionWhenClearAndReplacementSaveFail() = runBlocking {
        var now = 1_000_000L
        val credentials = MemoryCredentials()
        val sessions = MemorySessions()
        val first = manager(credentials, sessions, clock = { now })
        first.persistToken(token())
        val oldSession = sessions.session
        sessions.failClear = true
        sessions.failSave = true
        first.persistToken(token(access = "second-account", refresh = "second-refresh"))
        assertSame(oldSession, sessions.session)
        assertEquals("second-account", credentials.accessToken)
        assertTrue(runCatching { first.requireAccountSession() }.exceptionOrNull() is AccountSessionException.Unavailable)

        val calls = AtomicInteger()
        val restored = manager(credentials, sessions, clock = { now }, client = client {
            if (calls.incrementAndGet() == 1) Stub(503, "") else Stub(
                200,
                CNB_WITH_SESSION.replace("access-new", "second-account").replace("account-session", "second-session"),
            )
        })
        assertTrue(runCatching { restored.requireAccountSession() }.exceptionOrNull() is AccountSessionException.Unavailable)
        assertEquals(1, calls.get())
        assertEquals("second-account", credentials.accessToken)
        sessions.failClear = false
        sessions.failSave = false
        now += 5_001L
        assertEquals("second-session", restored.requireAccountSession().token)
        assertEquals(2, calls.get())
    }

    @Test
    fun networkAndUnknownHttpErrorsKeepCnbCredentials() {
        for (failure in listOf("network", "unknown", "invalid_client")) {
            val credentials = MemoryCredentials()
            val sessions = MemorySessions().apply { session = StoredAccountSession("existing-session", Long.MAX_VALUE) }
            val manager = manager(credentials, sessions, client = client {
                if (failure == "network") throw IOException("Do not log server details")
                Stub(400, "{\"error\":\"$failure\"}")
            })
            val generation = manager.accountGeneration.value
            assertNull(manager.refreshTokenBlocking("access-old"))
            assertEquals("access-old", credentials.accessToken)
            assertEquals("refresh-old", credentials.refreshToken)
            assertEquals(generation, manager.accountGeneration.value)
            assertNotNull(sessions.session)
        }
    }

    @Test
    fun onlyExplicitAuthenticationTerminalClearsBothStores() {
        for (code in listOf("invalid_grant", "invalid_token")) {
            val credentials = MemoryCredentials()
            val sessions = MemorySessions().apply { session = StoredAccountSession("existing-session", Long.MAX_VALUE) }
            val manager = manager(credentials, sessions, client = client { Stub(400, "{\"error\":\"$code\"}") })
            val generation = manager.accountGeneration.value
            assertNull(manager.refreshTokenBlocking("access-old"))
            assertFalse(manager.isLoggedIn)
            assertNull(credentials.refreshToken)
            assertNull(sessions.session)
            assertEquals(generation + 1L, manager.accountGeneration.value)
        }
    }

    @Test
    fun concurrent401AndSessionRecoveryUseOneRefreshRotation() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val manager = manager(client = client {
            calls.incrementAndGet()
            entered.countDown()
            assertTrue(release.await(5, TimeUnit.SECONDS))
            Stub(200, CNB_WITH_SESSION)
        })
        val pool = Executors.newFixedThreadPool(2)
        try {
            val api = pool.submit<String?> { manager.refreshTokenBlocking("access-old")?.accessToken }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val recovery = pool.submit<String> { runBlocking { manager.requireAccountSession() }.token }
            release.countDown()
            assertEquals("access-new", api.get(5, TimeUnit.SECONDS))
            assertEquals("account-session", recovery.get(5, TimeUnit.SECONDS))
            assertEquals(1, calls.get())
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun staleFailedAccessTokenReusesAlreadyRotatedTokenUnderLock() {
        val calls = AtomicInteger()
        val manager = manager(client = client { calls.incrementAndGet(); Stub(200, CNB_WITH_SESSION) })
        assertEquals("access-new", manager.refreshTokenBlocking("access-old")?.accessToken)
        assertEquals("access-new", manager.refreshTokenBlocking("access-old")?.accessToken)
        assertEquals(1, calls.get())
    }

    @Test
    fun unchangedAccessTokenStillDeduplicatesOldRequestByRefreshVersion() {
        val calls = AtomicInteger()
        val manager = manager(client = client {
            calls.incrementAndGet()
            Stub(200, CNB_WITH_SESSION.replace("access-new", "access-old"))
        })
        val requestVersion = manager.tokenRefreshVersion
        manager.refreshTokenBlocking("access-old", requestVersion)
        manager.refreshTokenBlocking("access-old", requestVersion)
        assertEquals(1, calls.get())
    }

    @Test
    fun bodyAndHeaderRetryAfterBlockRepeatedRecovery() = runBlocking {
        var now = 1_000_000L
        val calls = AtomicInteger()
        val credentials = MemoryCredentials()
        val manager = manager(credentials, clock = { now }, client = client {
            calls.incrementAndGet()
            Stub(429, "{\"error\":\"rate_limited\"}", "Retry-After" to "10")
        })
        repeat(2) {
            val failure = runCatching { manager.requireAccountSession(forceRefresh = true) }.exceptionOrNull()
            assertTrue(failure is AccountSessionException.RateLimited)
            assertEquals(10L, (failure as AccountSessionException.RateLimited).retryAfterSeconds)
        }
        assertEquals(1, calls.get())
        assertEquals("refresh-old", credentials.refreshToken)
        now += 10_001L
        runCatching { manager.requireAccountSession(forceRefresh = true) }
        assertEquals(2, calls.get())

        val unavailable = manager(clock = { now }, client = client {
            Stub(200, CNB_TOKEN.dropLast(1) + ",\"account_session\":null,\"account_session_error\":{\"error\":\"account_identity_unavailable\",\"retry_after\":8}}")
        })
        val failure = runCatching { unavailable.requireAccountSession() }.exceptionOrNull() as AccountSessionException.Unavailable
        assertEquals(8L, failure.retryAfterSeconds)
    }

    @Test
    fun logoutAndNewLoginRejectLateRefreshAndLateLoginResponse() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val credentials = MemoryCredentials()
        val manager = manager(credentials, client = client {
            entered.countDown()
            assertTrue(release.await(5, TimeUnit.SECONDS))
            Stub(200, CNB_WITH_SESSION)
        })
        val pool = Executors.newSingleThreadExecutor()
        try {
            val oldGeneration = manager.accountGeneration.value
            val refresh = pool.submit<TokenResponse?> { manager.refreshTokenBlocking("access-old") }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            manager.clearLocalSession()
            manager.persistToken(token(access = "second-account", refresh = "second-refresh"))
            assertFalse(manager.persistToken(token(access = "old-login"), expectedGeneration = oldGeneration))
            release.countDown()
            assertNull(refresh.get(5, TimeUnit.SECONDS))
            assertEquals("second-account", credentials.accessToken)
            assertEquals("second-refresh", credentials.refreshToken)
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun cancelledRecoveryStillPersistsRotationForUnchangedAccount() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val credentials = MemoryCredentials()
        val manager = manager(credentials, client = client {
            entered.countDown()
            assertTrue(release.await(5, TimeUnit.SECONDS))
            Stub(200, CNB_WITH_SESSION)
        })
        val recovery = launch(Dispatchers.Default) { manager.requireAccountSession(forceRefresh = true) }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        recovery.cancel()
        release.countDown()
        recovery.join()
        assertEquals("refresh-new", credentials.refreshToken)
        assertEquals("access-new", credentials.accessToken)
    }

    @Test
    fun revokeSnapshotUsesOldSessionAndNeverClearsNewLogin() = runBlocking {
        val credentials = MemoryCredentials()
        val requests = mutableListOf<Request>()
        val manager = manager(credentials, client = client { requests += it; Stub(204, "") })
        manager.persistToken(token())
        val old = manager.clearLocalSession()
        manager.persistToken(token(access = "second-account", refresh = "second-refresh"))
        manager.revoke(old)
        assertEquals("second-account", credentials.accessToken)
        assertEquals("second-refresh", credentials.refreshToken)
        assertEquals(2, requests.size)
        requests.forEach { assertEquals("Bearer account-session", it.header("Authorization")) }
        assertFalse(old.toString().contains("account-session"))
    }

    @Test
    fun directCredentialClearInvalidatesSessionAndGenerationSynchronously() {
        val credentials = MemoryCredentials()
        val sessions = MemorySessions().apply { session = StoredAccountSession("existing-session", Long.MAX_VALUE) }
        val manager = manager(credentials, sessions)
        val generation = manager.accountGeneration.value
        credentials.clearCredentials()
        assertNull(sessions.session)
        assertEquals(generation + 1, manager.accountGeneration.value)
        assertFalse(manager.isLoggedIn)
    }

    @Test
    fun missingRefreshAndUnsupportedDeliveryDoNotPretendUserLacksEligibility() = runBlocking {
        val credentials = MemoryCredentials().apply { refreshToken = null }
        val manager = manager(credentials)
        assertTrue(runCatching { manager.requireAccountSession() }.exceptionOrNull() is AccountSessionException.Unsupported)
        assertEquals("access-old", credentials.accessToken)
        manager.persistToken(OAuthPayloads.parseToken(CNB_TOKEN))
        assertTrue(runCatching { manager.requireAccountSession() }.exceptionOrNull() is AccountSessionException.Unsupported)
    }

    private fun manager(
        credentials: MemoryCredentials = MemoryCredentials(),
        sessions: MemorySessions = MemorySessions(),
        clock: () -> Long = { 1_000_000L },
        client: OkHttpClient = client { Stub(200, CNB_WITH_SESSION) },
    ): OAuthManager = OAuthManager(
        credentialStore = credentials,
        config = OAuthConfig(mode = OAuthMode.BROKER, authServiceBaseUrl = "https://auth.example"),
        client = client,
        installationIdProvider = object : InstallationIdProvider { override fun getOrCreate() = "installation-example-12345" },
        accountSessionStore = sessions,
        clock = clock,
    )

    private fun token(access: String = "access-new", refresh: String = "refresh-new", sessionTtl: Long = 3_600L, cnbTtl: Long = 28_800L) =
        TokenResponse(access, refresh, cnbTtl, "bearer", "", accountSessionDelivery = AccountSessionDelivery.Available("account-session", sessionTtl))

    private fun client(handler: (Request) -> Stub): OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val response = handler(request)
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(response.code).message("response")
            .apply { response.header?.let { header(it.first, it.second) } }
            .body(response.body.toResponseBody()).build()
    }.build()

    private data class Stub(val code: Int, val body: String, val header: Pair<String, String>? = null)
    private class MemoryCredentials : OAuthCredentialStore {
        override var accessToken: String? = "access-old"
        override var refreshToken: String? = "refresh-old"
        override var expiresAtMillis = 30_000_000L
        private var listener: (() -> Unit)? = null
        override fun setCredentialsClearedListener(listener: () -> Unit) { this.listener = listener }
        override fun clearCredentials() {
            accessToken = null
            refreshToken = null
            expiresAtMillis = 0L
            listener?.invoke()
        }
        override fun clear() = clearCredentials()
    }
    private class MemorySessions : AccountSessionStore {
        var session: StoredAccountSession? = null
        var failSave = false
        var failClear = false
        override fun readAccountSession() = session
        override fun saveAccountSession(session: StoredAccountSession) {
            if (failSave) throw IOException("Storage unavailable")
            this.session = session
        }
        override fun clearAccountSession() {
            if (failClear) throw IOException("Storage unavailable")
            session = null
        }
    }
    private companion object {
        const val CNB_TOKEN = """{"access_token":"access-new","refresh_token":"refresh-new","expires_in":28800,"token_type":"bearer"}"""
        const val SESSION = """{"token":"account-session","expires_in":3600,"token_type":"bearer"}"""
        const val CNB_WITH_SESSION = """{"access_token":"access-new","refresh_token":"refresh-new","expires_in":28800,"token_type":"bearer","account_session":{"token":"account-session","expires_in":3600,"token_type":"bearer"}}"""
        const val DEVICE = """{"id":"device-example","poll_token":"poll-example","user_code":"CODE","verification_uri":"https://cnb.example/device","expires_in":600,"interval":5}"""
    }
}
