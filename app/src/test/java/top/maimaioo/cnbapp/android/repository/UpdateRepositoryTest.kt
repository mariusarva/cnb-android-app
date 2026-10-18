package top.maimaioo.cnbapp.android.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import top.maimaioo.cnbapp.android.AppIdentity
import top.maimaioo.cnbapp.android.auth.AccountSessionException
import top.maimaioo.cnbapp.android.auth.AccountSessionProvider
import top.maimaioo.cnbapp.android.auth.InstallationIdProvider
import top.maimaioo.cnbapp.android.auth.StoredAccountSession
import top.maimaioo.cnbapp.android.data.model.ArtifactPayload
import top.maimaioo.cnbapp.android.data.model.ChannelEligibility
import top.maimaioo.cnbapp.android.data.model.InstallationRegistrationRequest
import top.maimaioo.cnbapp.android.data.model.InstallationRegistrationResponse
import top.maimaioo.cnbapp.android.data.model.ReleasePayload
import top.maimaioo.cnbapp.android.data.model.UpdateCheckResponse
import top.maimaioo.cnbapp.android.data.model.UpdatePayload
import top.maimaioo.cnbapp.android.network.UpdateApiService
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/** 共同协议 v1 的账号资格、恢复、重试上限与既有 APK 校验。 */
class UpdateRepositoryTest {
    @Test
    fun returningFromPickerKeepsConfirmedEligibilityUntilRevalidationCompletes() = runBlocking {
        val api = FakeUpdateApi()
        val repository = repository(api, updateChannel = "alpha")
        repository.verifyAlphaEligibility()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        api.delayedRegistration = {
            entered.complete(Unit)
            release.await()
            registrationResponse()
        }
        val request = async { repository.verifyAlphaEligibility(force = true) }
        withTimeout(3_000) { entered.await() }
        assertEquals(AlphaEligibilityState.Eligible, repository.alphaEligibility.value)
        assertEquals(1L, repository.eligibleAccountGeneration.value)
        release.complete(Unit)
        request.await()
        assertEquals(AlphaEligibilityState.Eligible, repository.alphaEligibility.value)
        api.delayedRegistration = { registrationResponse(alpha = false) }
        repository.verifyAlphaEligibility(force = true)
        assertEquals(AlphaEligibilityState.Ineligible, repository.alphaEligibility.value)
        assertNull(repository.eligibleAccountGeneration.value)
    }
    @Test
    fun registrationPayloadDoesNotInventAccountIdentityOrRetainInvitationInToString() {
        val request = InstallationRegistrationRequest(
            packageName = PACKAGE_NAME, versionCode = 14, versionName = "0.1.14-alpha.1",
            platform = "android", invitationCode = "claim-once",
        )
        val payload = Json.encodeToJsonElement(InstallationRegistrationRequest.serializer(), request).jsonObject
        assertEquals("android", payload["platform"]?.jsonPrimitive?.content)
        assertEquals("claim-once", payload["invitation_code"]?.jsonPrimitive?.content)
        assertFalse(payload.containsKey("user_id"))
        assertFalse(payload.containsKey("username"))
        assertFalse(request.toString().contains("claim-once"))
    }

    @Test
    fun newInstallationRestoresEligibleAccountWithoutAnyInvitationOrAlphaRelease() = runBlocking {
        val api = FakeUpdateApi()
        val repository = repository(api, updateChannel = "alpha")
        repository.verifyAlphaEligibility()
        assertEquals(AlphaEligibilityState.Eligible, repository.alphaEligibility.value)
        assertEquals(1L, repository.eligibleAccountGeneration.value)
        assertNull(api.registrationRequests.single().invitationCode)
        assertEquals(listOf("Bearer example-account-session-1"), api.registrationAuthorization)
        assertEquals(0, api.updateCheckCount)
    }

    @Test
    fun absenceOfNewVersionDoesNotRemoveEligibility() = runBlocking {
        val api = FakeUpdateApi(updateResponses = mutableListOf(Response.success(validUpdateResponse(available = false))))
        val repository = repository(api, updateChannel = "alpha")
        val result = repository.check("alpha")
        assertTrue(result is UpdateCheckResult.UpToDate)
        assertEquals(AlphaEligibilityState.Eligible, repository.alphaEligibility.value)
        assertEquals(result, repository.lastCheckResult.value)
    }

    @Test
    fun missingAlphaReleaseDoesNotMeanAccountIsIneligible() = runBlocking {
        val api = FakeUpdateApi(updateResponses = mutableListOf(errorResponse(404, "not_found")))
        val repository = repository(api, updateChannel = "alpha")
        assertFailure<UpdateResourceNotFoundException> { repository.check("alpha") }
        // 确认资格来自登记；更新资源错误不能改变账号资格。
        assertEquals(AlphaEligibilityState.Eligible, repository.alphaEligibility.value)
        assertEquals(1, api.registrationRequests.size)
    }

    @Test
    fun signedOutAccountCannotUseInstallationOnlyAlphaGrant() = runBlocking {
        val api = FakeUpdateApi()
        val provider = FakeAccountSessions(loggedIn = false)
        val repository = repository(api, provider, updateChannel = "alpha")
        repository.verifyAlphaEligibility()
        assertEquals(AlphaEligibilityState.SignedOut, repository.alphaEligibility.value)
        assertTrue(api.registrationRequests.isEmpty())
        assertNull(repository.eligibleAccountGeneration.value)
    }

    @Test
    fun missingProfileAndUnsupportedServiceAreNotInvitationFailures() = runBlocking {
        for ((failure, expected) in listOf(
            AccountSessionException.ProfileRequired() to AlphaEligibilityState.ProfileRequired,
            AccountSessionException.Unsupported() to AlphaEligibilityState.Unsupported,
            AccountSessionException.Unavailable() to AlphaEligibilityState.Unavailable,
        )) {
            val provider = FakeAccountSessions().apply { nextFailure = failure }
            val repository = repository(FakeUpdateApi(), provider, updateChannel = "alpha")
            repository.verifyAlphaEligibility()
            assertEquals(expected, repository.alphaEligibility.value)
        }
    }

    @Test
    fun explicitRetryRecoversUnsupportedSessionOnceButKeepsValidSessionCached() = runBlocking {
        val provider = FakeAccountSessions().apply { nextFailure = AccountSessionException.Unsupported() }
        val repository = repository(FakeUpdateApi(), provider, updateChannel = "alpha")
        repository.verifyAlphaEligibility()
        assertEquals(AlphaEligibilityState.Unsupported, repository.alphaEligibility.value)
        provider.nextFailure = AccountSessionException.Unsupported()
        repository.verifyAlphaEligibility(force = true)
        assertEquals(1, provider.forceRefreshCalls)
        assertEquals(AlphaEligibilityState.Eligible, repository.alphaEligibility.value)
        repository.verifyAlphaEligibility(force = true)
        assertEquals(1, provider.forceRefreshCalls)
    }

    @Test
    fun releaseBuildCanExplicitlyVerifyAndClaimAlphaAccountEligibility() = runBlocking {
        val repository = repository(FakeUpdateApi(), updateChannel = "release")
        assertEquals(AlphaEligibilityState.NotRequired, repository.alphaEligibility.value)
        repository.verifyAlphaEligibility()
        assertEquals(AlphaEligibilityState.Eligible, repository.alphaEligibility.value)
        assertEquals(1L, repository.eligibleAccountGeneration.value)
    }

    @Test
    fun expiredSessionIsNotSentAsEligibilityProof() = runBlocking {
        val provider = FakeAccountSessions().apply { expiresAtMillis = 1L }
        val api = FakeUpdateApi()
        val repository = repository(api, provider, updateChannel = "alpha")
        repository.verifyAlphaEligibility()
        assertEquals(AlphaEligibilityState.Unavailable, repository.alphaEligibility.value)
        assertTrue(api.registrationRequests.isEmpty())
    }

    @Test
    fun anonymousReleaseNeverAcquiresOrSendsSessionEvenWhenLoggedIn() = runBlocking {
        val provider = FakeAccountSessions()
        val api = FakeUpdateApi(updateResponses = mutableListOf(Response.success(validUpdateResponse("release", false))))
        val result = repository(api, provider).check("release")
        assertEquals(UpdateCheckResult.UpToDate("release", setOf("release")), result)
        assertEquals(0, provider.requireCalls)
        assertNull(api.registrationAuthorization.single())
        assertNull(api.updateAuthorization.single())
        assertNull(api.registrationRequests.single().invitationCode)
    }

    @Test
    fun anonymousReleaseWorksWhileSignedOut() = runBlocking {
        val provider = FakeAccountSessions(loggedIn = false)
        val api = FakeUpdateApi(updateResponses = mutableListOf(Response.success(validUpdateResponse("release", false))))
        assertTrue(repository(api, provider).check("release") is UpdateCheckResult.UpToDate)
        assertEquals(0, provider.requireCalls)
    }

    @Test
    fun authenticatedRegistrationWithoutAlphaIsExplicitlyIneligible() = runBlocking {
        val api = FakeUpdateApi(registrationResponses = mutableListOf(registrationResponse(alpha = false)))
        val repository = repository(api, updateChannel = "alpha")
        repository.verifyAlphaEligibility()
        assertEquals(AlphaEligibilityState.Ineligible, repository.alphaEligibility.value)
        assertEquals(0, api.updateCheckCount)
    }

    @Test
    fun claimOnlySendsInvitationToAuthenticatedRegistration() = runBlocking {
        val api = FakeUpdateApi(updateResponses = mutableListOf(Response.success(validUpdateResponse())))
        val repository = repository(api, updateChannel = "alpha")
        repository.registerAlphaInvitation(" claim-once ")
        repository.check("alpha")
        assertEquals("claim-once", api.registrationRequests[0].invitationCode)
        assertNull(api.registrationRequests[1].invitationCode)
        assertTrue(api.registrationAuthorization.all { it == "Bearer example-account-session-1" })
        assertEquals(listOf("Bearer example-account-session-1"), api.updateAuthorization)
    }

    @Test
    fun invalidInvitationIsAlwaysGenericAndDoesNotRevealServerDescription() = runBlocking {
        val api = FakeUpdateApi(registrationResponses = mutableListOf(errorResponse(403, "invalid_invitation", "already-bound-to-another-account")))
        val repository = repository(api, updateChannel = "alpha")
        val failure = assertFailure<InvalidInvitationException> { repository.registerAlphaInvitation("sensitive-invitation") }
        assertEquals("Invitation is not valid", failure.message)
        assertFalse(failure.toString().contains("sensitive-invitation"))
        assertFalse(failure.toString().contains("already-bound"))
        assertEquals(AlphaEligibilityState.Ineligible, repository.alphaEligibility.value)
    }

    @Test
    fun invalidSessionRecoversOnceAndUsesFreshSessionOnRetry() = runBlocking {
        val api = FakeUpdateApi(registrationResponses = mutableListOf(errorResponse(401, "invalid_account_session"), registrationResponse()))
        val provider = FakeAccountSessions()
        val repository = repository(api, provider, updateChannel = "alpha")
        repository.verifyAlphaEligibility()
        assertEquals(1, provider.forceRefreshCalls)
        assertEquals(listOf("Bearer example-account-session-1", "Bearer example-account-session-2"), api.registrationAuthorization)
        assertEquals(AlphaEligibilityState.Eligible, repository.alphaEligibility.value)
    }

    @Test
    fun sessionRecoveryBudgetIsSharedBetweenRegistrationAndUpdateCheck() = runBlocking {
        val api = FakeUpdateApi(
            registrationResponses = mutableListOf(errorResponse(401, "invalid_account_session"), registrationResponse()),
            updateResponses = mutableListOf(errorResponse(401, "invalid_account_session")),
        )
        val provider = FakeAccountSessions()
        val repository = repository(api, provider, updateChannel = "alpha")
        assertFailure<AccountSessionException.Unavailable> { repository.check("alpha") }
        assertEquals(1, provider.forceRefreshCalls)
        assertEquals(2, api.registrationRequests.size)
        assertEquals(1, api.updateCheckCount)
        assertEquals(AlphaEligibilityState.Unavailable, repository.alphaEligibility.value)
    }

    @Test
    fun invalidSessionDuringCheckIsReconfirmedByRegistrationWithNewSession() = runBlocking {
        val api = FakeUpdateApi(updateResponses = mutableListOf(
            errorResponse(401, "invalid_account_session"), Response.success(validUpdateResponse()),
        ))
        val provider = FakeAccountSessions()
        val repository = repository(api, provider, "alpha")
        assertTrue(repository.check("alpha") is UpdateCheckResult.Available)
        assertEquals(listOf("Bearer example-account-session-1", "Bearer example-account-session-2"), api.registrationAuthorization)
        assertEquals(1, provider.forceRefreshCalls)
        assertEquals(AlphaEligibilityState.Eligible, repository.alphaEligibility.value)
    }

    @Test
    fun rateLimitedUpdateCheckDoesNotRevokePreviouslyConfirmedAccountEligibility() = runBlocking {
        val api = FakeUpdateApi(updateResponses = mutableListOf(errorResponse(429, "rate_limited", retryAfter = "10")))
        val repository = repository(api, updateChannel = "alpha")
        val failure = assertFailure<RateLimitedException> { repository.check("alpha") }
        assertEquals(10L, failure.retryAfterSeconds)
        assertEquals(AlphaEligibilityState.Eligible, repository.alphaEligibility.value)
        assertEquals(1L, repository.eligibleAccountGeneration.value)
    }

    @Test
    fun installationRequiredCausesExactlyOneRegistrationAndCheckRetry() = runBlocking {
        val api = FakeUpdateApi(updateResponses = mutableListOf(errorResponse(403, "installation_required"), Response.success(validUpdateResponse())))
        repository(api).check("alpha")
        assertEquals(2, api.registrationRequests.size)
        assertEquals(2, api.updateCheckCount)
        assertTrue(api.registrationAuthorization.all { it == "Bearer example-account-session-1" })
        assertTrue(api.registrationRequests.all { it.invitationCode == null })
    }

    @Test
    fun sessionRefreshedDuringInstallationRetryRequiresNewAccountRegistration() = runBlocking {
        val api = FakeUpdateApi(updateResponses = mutableListOf(
            errorResponse(403, "installation_required"), errorResponse(401, "invalid_account_session"),
            Response.success(validUpdateResponse()),
        ))
        val provider = FakeAccountSessions()
        val repository = repository(api, provider, "alpha")
        val result = repository.check("alpha")
        assertTrue(result is UpdateCheckResult.Available)
        assertEquals(listOf("Bearer example-account-session-1", "Bearer example-account-session-1", "Bearer example-account-session-2"), api.registrationAuthorization)
        assertEquals(3, api.updateCheckCount)
        assertEquals(1, provider.forceRefreshCalls)
        assertEquals(AlphaEligibilityState.Eligible, repository.alphaEligibility.value)
        assertEquals(1L, repository.eligibleAccountGeneration.value)
    }

    @Test
    fun grantRevokedDuringInstallationAndSessionRetryCannotPublishSuccessfulUpdate() = runBlocking {
        val api = FakeUpdateApi(
            registrationResponses = mutableListOf(registrationResponse(), registrationResponse(), registrationResponse(alpha = false)),
            updateResponses = mutableListOf(errorResponse(403, "installation_required"),
                errorResponse(401, "invalid_account_session"), Response.success(validUpdateResponse())),
        )
        val repository = repository(api, updateChannel = "alpha")
        assertFailure<ChannelNotAllowedException> { repository.check("alpha") }
        assertEquals(AlphaEligibilityState.Ineligible, repository.alphaEligibility.value)
        assertNull(repository.eligibleAccountGeneration.value)
        assertNull(repository.lastCheckResult.value)
    }

    @Test
    fun rateLimitAfterSessionRecoveryDoesNotMakeExtraRegistration() = runBlocking {
        for (installationRetry in listOf(false, true)) {
            val responses = mutableListOf<Response<UpdateCheckResponse>>(
                errorResponse(401, "invalid_account_session"), errorResponse(429, "rate_limited", retryAfter = "10"),
            ).apply { if (installationRetry) add(0, errorResponse(403, "installation_required")) }
            val api = FakeUpdateApi(updateResponses = responses)
            val provider = FakeAccountSessions()
            val repository = repository(api, provider, "alpha")
            try {
                val failure = assertFailure<RateLimitedException> { repository.check("alpha") }
                assertEquals(10L, failure.retryAfterSeconds)
                assertEquals(if (installationRetry) 2 else 1, api.registrationRequests.size)
                assertEquals(if (installationRetry) 3 else 2, api.updateCheckCount)
                assertEquals(1, provider.forceRefreshCalls)
                assertEquals(AlphaEligibilityState.RateLimited(10L), repository.alphaEligibility.value)
                assertNull(repository.eligibleAccountGeneration.value)
                assertNull(repository.lastCheckResult.value)
            } finally {
                repository.resetForTest(provider)
            }
        }
    }

    @Test
    fun repeatedInstallationRequiredDoesNotLoop() = runBlocking {
        val api = FakeUpdateApi(updateResponses = mutableListOf(errorResponse(403, "installation_required"), errorResponse(403, "installation_required")))
        val failure = assertFailure<UpdateServiceHttpException> { repository(api).check("alpha") }
        assertEquals("installation_required", failure.errorCode)
        assertEquals(2, api.registrationRequests.size)
        assertEquals(2, api.updateCheckCount)
    }

    @Test
    fun rateLimitCountsDownAndRejectsEarlyRetryWithoutAnotherRequest() = runBlocking {
        var elapsed = 10_000L
        val api = FakeUpdateApi(registrationResponses = mutableListOf(errorResponse(429, "rate_limited", retryAfter = "10"), registrationResponse()))
        val repository = repository(api, updateChannel = "alpha", elapsed = { elapsed })
        repository.verifyAlphaEligibility()
        assertEquals(AlphaEligibilityState.RateLimited(10), repository.alphaEligibility.value)
        elapsed += 4_000L
        repository.verifyAlphaEligibility(force = true)
        assertEquals(AlphaEligibilityState.RateLimited(6), repository.alphaEligibility.value)
        assertEquals(1, api.registrationRequests.size)
        elapsed += 6_000L
        repository.verifyAlphaEligibility(force = true)
        assertEquals(AlphaEligibilityState.Eligible, repository.alphaEligibility.value)
        assertEquals(2, api.registrationRequests.size)
    }

    @Test
    fun identityRecoveryRetryAfterIsHonored() = runBlocking {
        var elapsed = 0L
        val provider = FakeAccountSessions().apply { nextFailure = AccountSessionException.Unavailable(5L) }
        val api = FakeUpdateApi()
        val repository = repository(api, provider, "alpha", elapsed = { elapsed })
        repository.verifyAlphaEligibility()
        assertEquals(AlphaEligibilityState.RateLimited(5), repository.alphaEligibility.value)
        elapsed = 2_000L
        repository.verifyAlphaEligibility(force = true)
        assertEquals(AlphaEligibilityState.RateLimited(3), repository.alphaEligibility.value)
        assertEquals(1, provider.requireCalls)
        repository.resetForTest(provider)
    }

    @Test
    fun verificationDuringExistingUpdateCooldownUsesRemainingDeadline() = runBlocking {
        for (channel in listOf("alpha", "release")) {
            val elapsed = AtomicLong(10_000L)
            val provider = FakeAccountSessions()
            val api = FakeUpdateApi(updateResponses = mutableListOf(errorResponse(429, "rate_limited", retryAfter = "10")))
            val repository = repository(api, provider, "alpha", elapsed::get)
            try {
                assertFailure<RateLimitedException> { repository.check(channel) }
                repository.verifyAlphaEligibility(force = true)
                val confirmed = channel == "alpha"
                assertEquals(if (confirmed) AlphaEligibilityState.Eligible else AlphaEligibilityState.RateLimited(10L), repository.alphaEligibility.value)
                elapsed.addAndGet(4_000L)
                withTimeout(3_000L) {
                    repository.alphaEligibility.first { it == if (confirmed) AlphaEligibilityState.Eligible else AlphaEligibilityState.RateLimited(6L) }
                }
                elapsed.addAndGet(6_000L)
                withTimeout(3_000L) {
                    repository.alphaEligibility.first { it == if (confirmed) AlphaEligibilityState.Eligible else AlphaEligibilityState.NotChecked }
                }
                assertEquals(1, api.registrationRequests.size)
                assertEquals(1, api.updateCheckCount)
            } finally {
                repository.resetForTest(provider)
            }
        }
    }

    @Test
    fun networkFailureNeverBecomesIneligibleOrSwitchesChannel() = runBlocking {
        val api = FakeUpdateApi().apply { registrationFailure = IOException("temporary") }
        val repository = repository(api, updateChannel = "alpha")
        repository.verifyAlphaEligibility()
        assertEquals(AlphaEligibilityState.Unavailable, repository.alphaEligibility.value)
        assertEquals(0, api.updateCheckCount)
        assertNull(api.checkChannel)
    }

    @Test
    fun switchingAccountRejectsLateResultsEvenWhenTransportIgnoresCancellation() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val api = FakeUpdateApi().apply {
            delayedRegistration = {
                started.complete(Unit)
                withContext(NonCancellable) { release.await() }
                registrationResponse()
            }
        }
        val provider = FakeAccountSessions()
        val repository = repository(api, provider, "alpha")
        val oldRequest = async { repository.verifyAlphaEligibility() }
        started.await()
        provider.switchAccount()
        repository.resetAccount()
        release.complete(Unit)
        assertFailure<CancellationException> { oldRequest.await() }
        assertEquals(AlphaEligibilityState.NotChecked, repository.alphaEligibility.value)
        assertNull(repository.eligibleAccountGeneration.value)
        assertNull(repository.lastCheckResult.value)
    }

    @Test
    fun repeatedResetForSameGenerationDoesNotEraseNewAccountConfirmation() = runBlocking {
        val provider = FakeAccountSessions()
        val repository = repository(FakeUpdateApi(), provider, "alpha")
        provider.switchAccount()
        repository.resetAccount()
        repository.verifyAlphaEligibility()
        repository.resetAccount()
        assertEquals(AlphaEligibilityState.Eligible, repository.alphaEligibility.value)
        assertEquals(2L, repository.eligibleAccountGeneration.value)
    }

    @Test
    fun successfulAlphaReleaseKeepsAllArtifactSafetyFields() = runBlocking {
        val api = FakeUpdateApi(updateResponses = mutableListOf(Response.success(validUpdateResponse())))
        val result = repository(api).check("alpha") as UpdateCheckResult.Available
        assertEquals("alpha", result.update.channel)
        assertEquals("0.1.15-alpha.1", result.update.versionName)
        assertEquals("修复登录状态恢复。", result.update.releaseNotes)
        assertEquals(setOf("a".repeat(64)), result.update.certificateSha256)
        assertEquals("a".repeat(64), result.update.sha256)
        assertEquals(1024L, result.update.sizeBytes)
    }

    @Test
    fun artifactUrlSchemeHostPortAndUserInfoAreValidated() = runBlocking {
        for (url in listOf(
            "http://downloads.example.test/app.apk", "https://untrusted.example.test/app.apk",
            "https://downloads.example.test:444/app.apk", "https://user:password@downloads.example.test/app.apk",
        )) {
            val api = FakeUpdateApi(updateResponses = mutableListOf(Response.success(validUpdateResponse(artifact = validArtifact().copy(url = url)))))
            assertFailure<InvalidUpdateManifestException> { repository(api).check("alpha") }
        }
    }

    @Test
    fun artifactHashSignatureSizeAndContentTypeAreValidated() = runBlocking {
        for (artifact in listOf(
            validArtifact().copy(sha256 = "bad"), validArtifact().copy(sizeBytes = 0),
            validArtifact().copy(sizeBytes = 512L * 1024L * 1024L + 1),
            validArtifact().copy(contentType = "text/html"),
        )) {
            val api = FakeUpdateApi(updateResponses = mutableListOf(Response.success(validUpdateResponse(artifact = artifact))))
            assertFailure<InvalidUpdateManifestException> { repository(api).check("alpha") }
        }
        val release = validRelease().copy(certificateSha256 = emptyList())
        val api = FakeUpdateApi(updateResponses = mutableListOf(Response.success(validUpdateResponse(release = release))))
        assertFailure<InvalidUpdateManifestException> { repository(api).check("alpha") }
        Unit
    }

    @Test
    fun updateEnvelopeRejectsWrongPackageChannelAndSchema() = runBlocking {
        for (response in listOf(
            validUpdateResponse().copy(packageName = "another.app"),
            validUpdateResponse().copy(channel = "release"), validUpdateResponse().copy(schemaVersion = 2),
            validUpdateResponse().copy(currentVersionCode = 999), validUpdateResponse().copy(channelEligible = false),
        )) {
            val api = FakeUpdateApi(updateResponses = mutableListOf(Response.success(response)))
            assertFailure<InvalidUpdateManifestException> { repository(api).check("alpha") }
        }
    }

    private fun repository(
        api: FakeUpdateApi,
        sessions: FakeAccountSessions = FakeAccountSessions(),
        updateChannel: String = "release",
        elapsed: () -> Long = { System.nanoTime() / 1_000_000L },
    ) = UpdateRepository(
        api = api, installationIdProvider = FixedInstallationId(), accountSessionProvider = sessions,
        currentVersionCode = 14, currentVersionName = "0.1.13", packageName = PACKAGE_NAME,
        abi = "arm64-v8a", allowedDownloadHosts = setOf("downloads.example.test"),
        updateChannel = updateChannel, elapsedRealtimeMillis = elapsed,
    )

    private fun UpdateRepository.resetForTest(provider: FakeAccountSessions) {
        provider.switchAccount()
        resetAccount()
    }

    private class FixedInstallationId : InstallationIdProvider {
        override fun getOrCreate(): String = "installation-id-123456"
    }

    private class FakeAccountSessions(private var loggedIn: Boolean = true) : AccountSessionProvider {
        private val generation = MutableStateFlow(1L)
        override val accountGeneration: StateFlow<Long> = generation
        override val isLoggedIn: Boolean get() = loggedIn
        var requireCalls = 0
        var forceRefreshCalls = 0
        var nextFailure: AccountSessionException? = null
        var expiresAtMillis = System.currentTimeMillis() + 3_600_000L
        private var sessionNumber = 1
        override suspend fun requireAccountSession(forceRefresh: Boolean): StoredAccountSession {
            requireCalls++
            if (!isLoggedIn) throw AccountSessionException.SignedOut()
            nextFailure?.let { nextFailure = null; throw it }
            if (forceRefresh) { forceRefreshCalls++; sessionNumber++ }
            return StoredAccountSession("example-account-session-$sessionNumber", expiresAtMillis)
        }
        fun switchAccount() { generation.value += 1L; sessionNumber++ }
    }

    private class FakeUpdateApi(
        private val registrationResponses: MutableList<Response<InstallationRegistrationResponse>> = mutableListOf(),
        private val updateResponses: MutableList<Response<UpdateCheckResponse>> = mutableListOf(),
    ) : UpdateApiService {
        val registrationRequests = mutableListOf<InstallationRegistrationRequest>()
        val registrationAuthorization = mutableListOf<String?>()
        val updateAuthorization = mutableListOf<String?>()
        var updateCheckCount = 0
        var checkChannel: String? = null
        var registrationFailure: Exception? = null
        var delayedRegistration: (suspend () -> Response<InstallationRegistrationResponse>)? = null
        override suspend fun registerInstallation(
            appId: String, appHeader: String, installationId: String,
            request: InstallationRegistrationRequest, authorization: String?,
        ): Response<InstallationRegistrationResponse> {
            registrationRequests += request
            registrationAuthorization += authorization
            registrationFailure?.let { throw it }
            delayedRegistration?.let { return it() }
            return if (registrationResponses.isEmpty()) registrationResponse() else registrationResponses.removeAt(0)
        }
        override suspend fun check(
            appId: String, appHeader: String, installationId: String, platform: String,
            channel: String, versionCode: Long, abi: String?, authorization: String?,
        ): Response<UpdateCheckResponse> {
            updateCheckCount++
            checkChannel = channel
            updateAuthorization += authorization
            return updateResponses.removeAt(0)
        }
    }

    private suspend inline fun <reified T : Throwable> assertFailure(crossinline action: suspend () -> Any?): T {
        try { action() } catch (failure: Throwable) {
            if (failure is T) return failure
            throw AssertionError("Expected ${T::class.java.simpleName}, got ${failure::class.java.simpleName}", failure)
        }
        throw AssertionError("Expected ${T::class.java.simpleName}")
    }

    companion object {
        private const val PACKAGE_NAME = "top.maimaioo.cnbapp.android"
        private fun registrationResponse(alpha: Boolean = true): Response<InstallationRegistrationResponse> = Response.success(
            InstallationRegistrationResponse(
                status = "registered", appId = AppIdentity.cnbAppId, installationStatus = "active",
                eligibleChannels = buildList {
                    add(ChannelEligibility("release", "public"))
                    if (alpha) add(ChannelEligibility("alpha", "invitation"))
                },
            ),
        )
        private fun validArtifact() = ArtifactPayload(
            url = "https://downloads.example.test/app.apk", sizeBytes = 1024, sha256 = "a".repeat(64),
            contentType = "application/vnd.android.package-archive",
        )
        private fun validRelease(artifact: ArtifactPayload = validArtifact()) = ReleasePayload(
            releaseId = "rel-1", versionCode = 15, versionName = "0.1.15-alpha.1", artifact = artifact,
            notes = "修复登录状态恢复。", certificateSha256 = listOf("a".repeat(64)),
        )
        private fun validUpdateResponse(
            channel: String = "alpha", available: Boolean = true,
            artifact: ArtifactPayload = validArtifact(), release: ReleasePayload? = validRelease(artifact),
        ) = UpdateCheckResponse(
            schemaVersion = 1, appId = AppIdentity.cnbAppId, packageName = PACKAGE_NAME,
            platform = "android", channel = channel, channelEligible = true, currentVersionCode = 14,
            minimumSupportedVersionCode = 1, update = UpdatePayload(available, false, release = release),
        )
        private fun <T> errorResponse(code: Int, error: String, description: String = "generic", retryAfter: String? = null): Response<T> {
            val raw = okhttp3.Response.Builder().request(okhttp3.Request.Builder().url("https://auth.example.test/").build())
                .protocol(okhttp3.Protocol.HTTP_1_1).code(code).message("error")
                .headers(Headers.Builder().apply { retryAfter?.let { add("Retry-After", it) } }.build()).build()
            return Response.error("{\"error\":\"$error\",\"error_description\":\"$description\"}".toResponseBody("application/json".toMediaType()), raw)
        }
    }
}
