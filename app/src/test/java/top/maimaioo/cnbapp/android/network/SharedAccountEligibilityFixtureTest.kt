package top.maimaioo.cnbapp.android.network

import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import top.maimaioo.cnbapp.android.auth.AccountSessionDelivery
import top.maimaioo.cnbapp.android.auth.AccountSessionDeliveryError
import top.maimaioo.cnbapp.android.auth.AccountSessionException
import top.maimaioo.cnbapp.android.auth.AccountSessionProvider
import top.maimaioo.cnbapp.android.auth.InstallationIdProvider
import top.maimaioo.cnbapp.android.auth.OAuthPayloads
import top.maimaioo.cnbapp.android.auth.StoredAccountSession
import top.maimaioo.cnbapp.android.auth.TokenResponse
import top.maimaioo.cnbapp.android.data.model.InstallationRegistrationRequest
import top.maimaioo.cnbapp.android.data.model.InstallationRegistrationResponse
import top.maimaioo.cnbapp.android.data.model.UpdateCheckResponse
import top.maimaioo.cnbapp.android.repository.AlphaEligibilityState
import top.maimaioo.cnbapp.android.repository.ChannelNotAllowedException
import top.maimaioo.cnbapp.android.repository.InvalidInvitationException
import top.maimaioo.cnbapp.android.repository.RateLimitedException
import top.maimaioo.cnbapp.android.repository.UpdateCheckResult
import top.maimaioo.cnbapp.android.repository.UpdateRepository

/**
 * 对照 Auth-Service ff4f6a6 的完整 17 例交付 fixture，验证现有生产模型与解析路径。
 * 来源：docs/fixtures/account-eligibility-v1.json；仅使用脱敏样例，不代表已部署联调。
 */
class SharedAccountEligibilityFixtureTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val fixture = json.parseToJsonElement(requireNotNull(javaClass.classLoader?.getResource(
        "account-eligibility-v1/auth-service-account-eligibility-v1.json",
    )).readText()).jsonObject
    private val examples = fixture.getValue("examples").jsonObject

    @Test
    fun deliveredFixtureContainsAllSeventeenProtocolExamples() {
        assertEquals("account-eligibility-v1", fixture.getValue("protocol_version").jsonPrimitive.content)
        assertEquals(setOf(
            "poll_authorized", "refresh_authorized", "poll_identity_unavailable", "refresh_identity_unavailable",
            "refresh_profile_required", "installation_anonymous", "installation_account_without_grant",
            "installation_claim", "installation_restore_new_device", "account_session_required",
            "invalid_account_session", "channel_not_allowed", "installation_required", "invalid_invitation",
            "update_alpha", "rate_limited", "revoke",
        ), examples.keys)
    }

    @Test
    fun registrationResponseModelsReadPublicAndAccountGrants() {
        for ((name, channels) in listOf(
            "installation_anonymous" to listOf("release"),
            "installation_account_without_grant" to listOf("release"),
            "installation_claim" to listOf("release", "alpha"),
            "installation_restore_new_device" to listOf("release", "alpha"),
        )) {
            val response = json.decodeFromString<InstallationRegistrationResponse>(body(name).toString())
            assertEquals("registered", response.status)
            assertEquals("cnb-android-app", response.appId)
            assertEquals("active", response.installationStatus)
            assertEquals(channels, response.eligibleChannels.map { it.channel })
            assertTrue(response.eligibleChannels.all { it.expiresAt == null })
            assertEquals(3600L, response.nextUpdateCheckAfter)
            assertEquals("private, no-store", example(name).getValue("headers").jsonObject.getValue("Cache-Control").jsonPrimitive.content)
        }
    }

    @Test
    fun pollAndRefreshParseDifferentTokenLayoutsAndDynamicSessionExpiry() {
        val poll = parseOAuth("poll_authorized")
        val refresh = parseOAuth("refresh_authorized")
        for (token in listOf(poll, refresh)) {
            assertEquals("example-cnb-access-token", token.accessToken)
            assertEquals("example-cnb-refresh-token", token.refreshToken)
            assertEquals(28800L, token.expiresIn)
            val session = token.accountSessionDelivery as AccountSessionDelivery.Available
            assertEquals("example-authservice-session-token", session.token)
            assertEquals(3600L, session.expiresIn)
        }
        for (ttl in listOf(1L, 17L, 900L)) {
            val refreshFields = body("refresh_authorized").jsonObject
            val changedSession = JsonObject(refreshFields.getValue("account_session").jsonObject +
                ("expires_in" to JsonPrimitive(ttl)))
            val changedFields = JsonObject(refreshFields + ("account_session" to changedSession))
            val token = OAuthPayloads.parseTokenObject(changedFields)
            assertEquals(ttl, (token.accountSessionDelivery as AccountSessionDelivery.Available).expiresIn)
        }
    }

    @Test
    fun partialOAuthSuccessKeepsCnbCredentialsAndClassifiesIdentityFailures() {
        for (name in listOf("poll_identity_unavailable", "refresh_identity_unavailable", "refresh_profile_required")) {
            val token = parseOAuth(name)
            assertEquals("example-cnb-access-token", token.accessToken)
            assertEquals("example-cnb-refresh-token", token.refreshToken)
            val failure = token.accountSessionDelivery as AccountSessionDelivery.Failed
            if (name == "refresh_profile_required") {
                assertEquals(AccountSessionDeliveryError.PROFILE_REQUIRED, failure.error)
                assertNull(failure.retryAfterSeconds)
            } else {
                assertEquals(AccountSessionDeliveryError.UNAVAILABLE, failure.error)
                assertEquals(5L, failure.retryAfterSeconds)
            }
        }
    }

    @Test
    fun restoredInstallationAndAlphaUpdateFixturePassProductionValidation() = runBlocking {
        val api = FixtureApi()
        val repository = repository(api)
        repository.verifyAlphaEligibility()
        assertEquals(AlphaEligibilityState.Eligible, repository.alphaEligibility.value)
        assertEquals(0, api.checkCalls)
        assertNull(api.registrationRequests.single().invitationCode)
        val result = repository.check("alpha") as UpdateCheckResult.Available
        assertEquals("0.1.15-alpha.2", result.update.versionName)
        assertEquals(140002L, result.update.versionCode)
        assertEquals("当前 APK 的更新说明。", result.update.releaseNotes)
        assertEquals("https://download.example.com/app-alpha.2.apk", result.update.downloadUrl)
        assertEquals(48123456L, result.update.sizeBytes)
        assertEquals("a".repeat(64), result.update.sha256)
        assertEquals(setOf("b".repeat(64)), result.update.certificateSha256)
        assertEquals(setOf("release", "alpha"), result.eligibleChannels)
    }

    @Test
    fun explicitNoGrantAndInvitationErrorFixturesRemainDistinct() = runBlocking {
        val noGrant = repository(FixtureApi(registrations = mutableListOf("installation_account_without_grant")))
        noGrant.verifyAlphaEligibility()
        assertEquals(AlphaEligibilityState.Ineligible, noGrant.alphaEligibility.value)
        val claim = repository(FixtureApi(registrations = mutableListOf("invalid_invitation")))
        val failure = expectFailure<InvalidInvitationException> { claim.registerAlphaInvitation("example-invitation-code") }
        assertEquals("Invitation is not valid", failure.message)
        assertFalse(failure.toString().contains("error_description"))
        assertEquals(AlphaEligibilityState.Ineligible, claim.alphaEligibility.value)
    }

    @Test
    fun authenticationErrorFixturesUseOneRecoveryAndDoNotMeanNoGrant() = runBlocking {
        for (name in listOf("account_session_required", "invalid_account_session")) {
            val sessions = FixtureSessions()
            val api = FixtureApi(checks = mutableListOf(name, name))
            val repository = repository(api, sessions)
            expectFailure<AccountSessionException.Unavailable> { repository.check("alpha") }
            assertEquals(1, sessions.refreshCalls)
            assertEquals(2, api.checkCalls)
            assertEquals(AlphaEligibilityState.Unavailable, repository.alphaEligibility.value)
            assertNull(repository.eligibleAccountGeneration.value)
        }
    }

    @Test
    fun installationAndChannelErrorsFollowDeliveredStatusCodes() = runBlocking {
        val installationApi = FixtureApi(checks = mutableListOf("installation_required", "update_alpha"))
        assertTrue(repository(installationApi).check("alpha") is UpdateCheckResult.Available)
        assertEquals(2, installationApi.registrationRequests.size)
        assertEquals(2, installationApi.checkCalls)
        val rejected = repository(FixtureApi(checks = mutableListOf("channel_not_allowed")))
        expectFailure<ChannelNotAllowedException> { rejected.check("alpha") }
        assertEquals(AlphaEligibilityState.Ineligible, rejected.alphaEligibility.value)
        assertNull(rejected.lastCheckResult.value)
    }

    @Test
    fun rateLimitFixturePreservesConfirmedGrantAndHonorsHeaderDeadline() = runBlocking {
        val elapsed = AtomicLong(10_000L)
        val sessions = FixtureSessions()
        val api = FixtureApi(checks = mutableListOf("rate_limited"))
        val repository = repository(api, sessions, elapsed::get)
        try {
            val failure = expectFailure<RateLimitedException> { repository.check("alpha") }
            assertEquals(5L, failure.retryAfterSeconds)
            assertEquals(AlphaEligibilityState.Eligible, repository.alphaEligibility.value)
            elapsed.addAndGet(2_000L)
            val remaining = expectFailure<RateLimitedException> { repository.check("alpha") }
            assertEquals(3L, remaining.retryAfterSeconds)
            assertEquals(1, api.checkCalls)
            assertEquals(1, api.registrationRequests.size)
        } finally {
            sessions.generation.value += 1L
            repository.resetAccount()
        }
    }

    private fun parseOAuth(name: String): TokenResponse {
        val fields = body(name).jsonObject
        val tokenFields = if (name.startsWith("poll_")) fields.getValue("token").jsonObject else fields
        return OAuthPayloads.parseTokenObject(tokenFields, accountFields = fields)
    }

    private fun example(name: String): JsonObject = examples.getValue(name).jsonObject
    private fun body(name: String) = example(name).getValue("body")

    private fun repository(
        api: FixtureApi,
        sessions: FixtureSessions = FixtureSessions(),
        elapsed: () -> Long = { System.nanoTime() / 1_000_000L },
    ) = UpdateRepository(
        api = api,
        installationIdProvider = object : InstallationIdProvider {
            override fun getOrCreate() = fixture.getValue("common_headers").jsonObject
                .getValue("X-Installation-ID").jsonPrimitive.content
        },
        accountSessionProvider = sessions, currentVersionCode = 140001L, currentVersionName = "0.1.15-alpha.1",
        appId = "cnb-android-app", packageName = "top.maimaioo.cnbapp.android", abi = "arm64-v8a",
        allowedDownloadHosts = setOf("download.example.com"), updateChannel = "alpha", elapsedRealtimeMillis = elapsed,
    )

    private class FixtureSessions : AccountSessionProvider {
        val generation = MutableStateFlow(1L)
        override val accountGeneration: StateFlow<Long> = generation
        override val isLoggedIn = true
        var refreshCalls = 0
        override suspend fun requireAccountSession(forceRefresh: Boolean): StoredAccountSession {
            if (forceRefresh) refreshCalls++
            return StoredAccountSession("example-authservice-session-$refreshCalls", Long.MAX_VALUE)
        }
    }

    private inner class FixtureApi(
        private val registrations: MutableList<String> = mutableListOf("installation_restore_new_device"),
        private val checks: MutableList<String> = mutableListOf("update_alpha"),
    ) : UpdateApiService {
        val registrationRequests = mutableListOf<InstallationRegistrationRequest>()
        var checkCalls = 0
        override suspend fun registerInstallation(
            appId: String, appHeader: String, installationId: String,
            request: InstallationRegistrationRequest, authorization: String?,
        ): Response<InstallationRegistrationResponse> {
            registrationRequests += request
            return fixtureResponse(if (registrations.size > 1) registrations.removeAt(0) else registrations.single())
        }
        override suspend fun check(
            appId: String, appHeader: String, installationId: String, platform: String,
            channel: String, versionCode: Long, abi: String?, authorization: String?,
        ): Response<UpdateCheckResponse> {
            checkCalls++
            return fixtureResponse(checks.removeAt(0))
        }
    }

    private inline fun <reified T> fixtureResponse(name: String): Response<T> {
        val entry = example(name)
        val status = entry.getValue("status").jsonPrimitive.long.toInt()
        if (status in 200..299) return Response.success(status, json.decodeFromString<T>(body(name).toString()))
        val headers = Headers.Builder().apply {
            entry["headers"]?.jsonObject?.forEach { (key, value) -> add(key, value.jsonPrimitive.content) }
        }.build()
        val raw = okhttp3.Response.Builder().request(Request.Builder().url("https://auth.example.com/").build())
            .protocol(Protocol.HTTP_1_1).code(status).message("fixture").headers(headers).build()
        return Response.error(body(name).toString().toResponseBody("application/json".toMediaType()), raw)
    }

    private suspend inline fun <reified T : Throwable> expectFailure(crossinline action: suspend () -> Any?): T {
        try {
            action()
        } catch (failure: Throwable) {
            if (failure is T) return failure
            throw AssertionError("Expected ${T::class.java.simpleName}, got ${failure::class.java.simpleName}", failure)
        }
        throw AssertionError("Expected ${T::class.java.simpleName}")
    }
}
