package top.maimaioo.cnbapp.android.repository

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import top.maimaioo.cnbapp.android.AppIdentity
import top.maimaioo.cnbapp.android.auth.AlphaInvitationProvider
import top.maimaioo.cnbapp.android.auth.InstallationIdProvider
import top.maimaioo.cnbapp.android.data.model.ArtifactPayload
import top.maimaioo.cnbapp.android.data.model.ChannelEligibility
import top.maimaioo.cnbapp.android.data.model.InstallationRegistrationRequest
import top.maimaioo.cnbapp.android.data.model.InstallationRegistrationResponse
import top.maimaioo.cnbapp.android.data.model.ReleasePayload
import top.maimaioo.cnbapp.android.data.model.UpdateCheckResponse
import top.maimaioo.cnbapp.android.data.model.UpdatePayload
import top.maimaioo.cnbapp.android.network.UpdateApiService

class UpdateRepositoryTest {

    @Test
    fun installationRegistrationPayloadIncludesRequiredPlatform() {
        val request = InstallationRegistrationRequest(
            packageName = "top.maimaioo.cnbapp.android",
            versionCode = 140003,
            versionName = "0.1.14-alpha.3",
            platform = "android",
        )

        val payload = Json.encodeToJsonElement(InstallationRegistrationRequest.serializer(), request)

        assertEquals("android", payload.jsonObject["platform"]?.jsonPrimitive?.content)
    }

    @Test
    fun registersInstallationAndChecksNestedAlphaRelease() = runBlocking {
        val api = FakeUpdateApi(
            registrationResponses = mutableListOf(
                registrationResponse(ChannelEligibility("release", "public")),
                registrationResponse(
                    ChannelEligibility("release", "public"),
                    ChannelEligibility("alpha", "invitation"),
                ),
            ),
            updateResponses = mutableListOf(Response.success(validUpdateResponse())),
        )

        val result = repository(api).check("alpha", "invite-code")

        assertTrue(result is UpdateCheckResult.Available)
        val update = (result as UpdateCheckResult.Available).update
        assertEquals("alpha", update.channel)
        assertEquals("0.1.15-alpha.1", update.versionName)
        assertEquals("修复登录状态恢复。", update.releaseNotes)
        assertEquals(setOf("a".repeat(64)), update.certificateSha256)
        assertEquals(setOf("release", "alpha"), result.eligibleChannels)
        assertEquals(AppIdentity.cnbAppId, api.registerAppId)
        assertEquals("installation-id-123456", api.registerInstallationId)
        assertEquals(2, api.registrationRequests.size)
        assertEquals(null, api.registrationRequests[0].invitationCode)
        assertEquals("invite-code", api.registrationRequests[1].invitationCode)
        assertEquals("alpha", api.checkChannel)
        assertEquals("installation-id-123456", api.checkInstallationId)
    }

    @Test
    fun registrationDoesNotSendInvitationWhenCheckingRelease() = runBlocking {
        val api = FakeUpdateApi(
            updateResponses = mutableListOf(
                Response.success(
                    validUpdateResponse(
                        channel = "release",
                        available = false,
                        release = null,
                    ),
                ),
            ),
        )

        val result = repository(api).check("release")

        assertEquals(UpdateCheckResult.UpToDate("release", setOf("release", "alpha")), result)
        assertEquals(null, api.registrationRequests.single().invitationCode)
    }

    @Test(expected = ChannelNotAllowedException::class)
    fun rejectsAlphaChannelWhenInstallationIsNotEligible() = runBlocking<Unit> {
        val api = FakeUpdateApi(
            registrationResponse = Response.success(
                InstallationRegistrationResponse(
                    status = "registered",
                    appId = AppIdentity.cnbAppId,
                    installationStatus = "active",
                    eligibleChannels = listOf(ChannelEligibility("release", "public")),
                ),
            ),
            updateResponses = mutableListOf(),
        )

        repository(api).check("alpha")
    }

    @Test
    fun installationRequiredCausesOneReregistrationAndRetry() = runBlocking {
        val api = FakeUpdateApi(
            updateResponses = mutableListOf(
                errorResponse(403, """{"error":"installation_required"}"""),
                Response.success(
                    validUpdateResponse(
                        channel = "release",
                        available = false,
                        release = null,
                    ),
                ),
            ),
        )

        val result = repository(api).check("release")

        assertTrue(result is UpdateCheckResult.UpToDate)
        assertEquals(2, api.registrationRequests.size)
        assertEquals(2, api.updateCheckCount)
    }

    @Test
    fun missingChannelResourceIsDistinguishedFromNetworkFailure() = runBlocking {
        val api = FakeUpdateApi(
            updateResponses = mutableListOf(errorResponse(404, """{"error":"not_found"}""")),
        )

        val error = try {
            repository(api).check("alpha")
            throw AssertionError("Expected a missing-resource error")
        } catch (error: UpdateResourceNotFoundException) {
            error
        }

        assertEquals("alpha", error.channel)
    }

    @Test
    fun otherHttpErrorsPreserveStatusAndServiceErrorCode() = runBlocking {
        val api = FakeUpdateApi(
            updateResponses = mutableListOf(errorResponse(503, """{"error":"service_unavailable"}""")),
        )

        val error = try {
            repository(api).check("alpha")
            throw AssertionError("Expected an HTTP service error")
        } catch (error: UpdateServiceHttpException) {
            error
        }

        assertEquals(503, error.statusCode)
        assertEquals("service_unavailable", error.errorCode)
    }

    @Test(expected = InvalidUpdateManifestException::class)
    fun nonAllowlistedOrHttpArtifactUrlIsRejected() = runBlocking<Unit> {
        val api = FakeUpdateApi(
            updateResponses = mutableListOf(
                Response.success(
                    validUpdateResponse(
                        artifact = ArtifactPayload(
                            url = "http://downloads.example.test/app.apk",
                            sizeBytes = 1024,
                            sha256 = "a".repeat(64),
                            contentType = "application/vnd.android.package-archive",
                        ),
                    ),
                ),
            ),
        )
        repository(api).check("release")
    }

    @Test(expected = InvalidUpdateManifestException::class)
    fun nonAllowlistedHttpsArtifactUrlIsRejected() = runBlocking<Unit> {
        val api = FakeUpdateApi(
            updateResponses = mutableListOf(
                Response.success(
                    validUpdateResponse(
                        artifact = ArtifactPayload(
                            url = "https://untrusted.example.test/app.apk",
                            sizeBytes = 1024,
                            sha256 = "a".repeat(64),
                            contentType = "application/vnd.android.package-archive",
                        ),
                    ),
                ),
            ),
        )

        repository(api).check("alpha")
    }

    @Test(expected = InvalidInvitationException::class)
    fun invalidInvitationReturnsGenericDomainError() = runBlocking<Unit> {
        val api = FakeUpdateApi(
            registrationResponses = mutableListOf(
                registrationResponse(ChannelEligibility("release", "public")),
                errorResponse(403, """{"error":"invalid_invitation"}"""),
            ),
            updateResponses = mutableListOf(Response.success(validUpdateResponse())),
        )
        repository(api).check("alpha", "not-valid")
    }

    @Test
    fun updateRequestsCarryNoInvitationOrAuthorizationValue() = runBlocking {
        val api = FakeUpdateApi(
            registrationResponses = mutableListOf(
                registrationResponse(ChannelEligibility("release", "public")),
                registrationResponse(
                    ChannelEligibility("release", "public"),
                    ChannelEligibility("alpha", "invitation"),
                ),
            ),
            updateResponses = mutableListOf(Response.success(validUpdateResponse())),
        )

        repository(api).check("alpha", "single-use-invitation")

        assertEquals("single-use-invitation", api.registrationRequests[1].invitationCode)
        assertEquals("alpha", api.checkChannel)
        assertFalse(api.checkHeaders.contains("Authorization"))
    }

    @Test
    fun alphaEligibilityVerificationUsesSavedInvitation() = runBlocking {
        val api = FakeUpdateApi(
            registrationResponses = mutableListOf(
                registrationResponse(
                    ChannelEligibility("release", "public"),
                ),
                registrationResponse(
                    ChannelEligibility("release", "public"),
                    ChannelEligibility("alpha", "invitation"),
                ),
            ),
            updateResponses = mutableListOf(),
        )
        val invitation = FakeAlphaInvitationProvider("saved-invitation")
        val updateRepository = repository(api, invitation, updateChannel = "alpha")

        updateRepository.verifyAlphaEligibility()

        assertEquals(2, api.registrationRequests.size)
        assertEquals(null, api.registrationRequests[0].invitationCode)
        assertEquals("saved-invitation", api.registrationRequests[1].invitationCode)
        assertEquals(AlphaEligibilityState.Eligible, updateRepository.alphaEligibility.value)
    }

    @Test
    fun alphaEligibilityVerificationDoesNotResubmitInvitationWhenAlreadyEligible() = runBlocking {
        val api = FakeUpdateApi(
            registrationResponse = registrationResponse(
                ChannelEligibility("release", "public"),
                ChannelEligibility("alpha", "invitation"),
            ),
            updateResponses = mutableListOf(),
        )
        val invitation = FakeAlphaInvitationProvider("expired-window-invitation")
        val updateRepository = repository(api, invitation, updateChannel = "alpha")

        updateRepository.verifyAlphaEligibility()

        assertEquals(1, api.registrationRequests.size)
        assertEquals(null, api.registrationRequests.single().invitationCode)
        assertEquals(AlphaEligibilityState.Eligible, updateRepository.alphaEligibility.value)
    }

    private fun registrationResponse(
        vararg eligibleChannels: ChannelEligibility,
    ): Response<InstallationRegistrationResponse> = Response.success(
        InstallationRegistrationResponse(
            status = "registered",
            appId = AppIdentity.cnbAppId,
            installationStatus = "active",
            eligibleChannels = eligibleChannels.toList(),
        ),
    )

    @Test
    fun registeringAlphaInvitationPersistsItAfterEligibilityIsConfirmed() = runBlocking {
        val api = FakeUpdateApi(
            registrationResponses = mutableListOf(
                registrationResponse(ChannelEligibility("release", "public")),
                registrationResponse(
                    ChannelEligibility("release", "public"),
                    ChannelEligibility("alpha", "invitation"),
                ),
            ),
            updateResponses = mutableListOf(),
        )
        val invitation = FakeAlphaInvitationProvider()
        val updateRepository = repository(api, invitation, updateChannel = "alpha")

        updateRepository.registerAlphaInvitation("new-invitation")

        assertEquals("new-invitation", invitation.value)
        assertEquals(AlphaEligibilityState.Eligible, updateRepository.alphaEligibility.value)
    }

    private fun repository(
        api: FakeUpdateApi,
        invitation: AlphaInvitationProvider? = null,
        updateChannel: String = "release",
    ) = UpdateRepository(
        api = api,
        installationIdProvider = FixedInstallationId(),
        alphaInvitationProvider = invitation,
        currentVersionCode = 14,
        currentVersionName = "0.1.13",
        abi = "arm64-v8a",
        allowedDownloadHosts = setOf("downloads.example.test"),
        updateChannel = updateChannel,
    )

    private class FixedInstallationId : InstallationIdProvider {
        override fun getOrCreate(): String = "installation-id-123456"
    }

    private class FakeAlphaInvitationProvider(
        initialValue: String? = null,
    ) : AlphaInvitationProvider {
        var value: String? = initialValue
            private set

        override fun getAlphaInvitation(): String? = value

        override fun saveAlphaInvitation(value: String) {
            this.value = value
        }

        override fun clearAlphaInvitation() {
            value = null
        }
    }

    private class FakeUpdateApi(
        private val registrationResponse: Response<InstallationRegistrationResponse> =
            Response.success(
                InstallationRegistrationResponse(
                    status = "registered",
                    appId = AppIdentity.cnbAppId,
                    installationStatus = "active",
                    eligibleChannels = listOf(
                        ChannelEligibility("release", "public"),
                        ChannelEligibility("alpha", "invitation"),
                    ),
                ),
            ),
        private val registrationResponses: MutableList<Response<InstallationRegistrationResponse>>? = null,
        private val updateResponses: MutableList<Response<UpdateCheckResponse>>,
    ) : UpdateApiService {
        val registrationRequests = mutableListOf<InstallationRegistrationRequest>()
        var registerAppId: String? = null
        var registerInstallationId: String? = null
        var checkInstallationId: String? = null
        var checkChannel: String? = null
        var checkHeaders = emptySet<String>()
        var updateCheckCount = 0

        override suspend fun registerInstallation(
            appId: String,
            appHeader: String,
            installationId: String,
            request: InstallationRegistrationRequest,
        ): Response<InstallationRegistrationResponse> {
            registerAppId = appHeader
            registerInstallationId = installationId
            registrationRequests += request
            return registrationResponses?.takeIf { it.isNotEmpty() }?.removeAt(0) ?: registrationResponse
        }

        override suspend fun check(
            appId: String,
            appHeader: String,
            installationId: String,
            platform: String,
            channel: String,
            versionCode: Long,
            abi: String?,
        ): Response<UpdateCheckResponse> {
            updateCheckCount += 1
            checkInstallationId = installationId
            checkChannel = channel
            checkHeaders = setOf("X-App-ID", "X-Installation-ID")
            return updateResponses.removeAt(0)
        }
    }

    private fun validUpdateResponse(
        channel: String = "alpha",
        available: Boolean = true,
        artifact: ArtifactPayload = ArtifactPayload(
            url = "https://downloads.example.test/app.apk",
            sizeBytes = 1024,
            sha256 = "a".repeat(64),
            contentType = "application/vnd.android.package-archive",
        ),
        release: ReleasePayload? = ReleasePayload(
            releaseId = "rel-1",
            versionCode = 15,
            versionName = "0.1.15-alpha.1",
            artifact = artifact,
            notes = "修复登录状态恢复。",
            certificateSha256 = listOf("a".repeat(64)),
        ),
    ) = UpdateCheckResponse(
        schemaVersion = 1,
        appId = AppIdentity.cnbAppId,
        packageName = "top.maimaioo.cnbapp.android",
        platform = "android",
        channel = channel,
        channelEligible = true,
        currentVersionCode = 14,
        minimumSupportedVersionCode = 1,
        update = UpdatePayload(available = available, required = false, release = release),
    )

    private fun <T> errorResponse(code: Int, body: String): Response<T> =
        Response.error(
            code,
            body.toResponseBody("application/json".toMediaType()),
        )
}
