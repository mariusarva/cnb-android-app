package top.maimaioo.cnbapp.android.repository

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.maimaioo.cnbapp.android.AppIdentity
import top.maimaioo.cnbapp.android.data.local.UpdateGrantStore
import top.maimaioo.cnbapp.android.data.model.UpdateCheckRequest
import top.maimaioo.cnbapp.android.data.model.UpdateCheckResponse
import top.maimaioo.cnbapp.android.network.UpdateApiService

class UpdateRepositoryTest {

    @Test
    fun stableManifestWithNewVersionIsAcceptedAndGrantIsStored() = runBlocking {
        val store = MemoryGrantStore()
        val api = FakeUpdateApi(
            UpdateCheckResponse(
                available = true,
                channel = "alpha",
                grantToken = "short-lived-grant",
                versionName = "1.1.0",
                versionCode = 2,
                releaseName = "Alpha 1.1.0",
                downloadUrl = "https://downloads.example.test/cnbapp-alpha.apk",
                sha256 = "a".repeat(64),
                size = 123L,
            ),
        )

        val result = UpdateRepository(api, store, currentVersionCode = 1).check("invite-code")

        assertEquals("short-lived-grant", store.grantToken)
        assertTrue(result is UpdateCheckResult.Available)
        assertEquals("alpha", (result as UpdateCheckResult.Available).update.channel)
        assertEquals(AppIdentity.cnbAppId, api.lastAppId)
        assertEquals("invite-code", api.lastRequest?.inviteCode)
    }

    @Test
    fun olderManifestIsReportedAsUpToDate() = runBlocking {
        val response = UpdateCheckResponse(
            available = true,
            channel = "stable",
            versionName = "0.9.0",
            versionCode = 1,
            downloadUrl = "https://downloads.example.test/cnbapp.apk",
            sha256 = "b".repeat(64),
        )

        val result = UpdateRepository(
            FakeUpdateApi(response),
            MemoryGrantStore(),
            currentVersionCode = 2,
        ).check()

        assertEquals(UpdateCheckResult.UpToDate("stable"), result)
    }

    @Test(expected = InvalidUpdateManifestException::class)
    fun manifestWithoutHttpsAndChecksumIsRejected() {
        runBlocking {
            UpdateRepository(
                FakeUpdateApi(
                    UpdateCheckResponse(
                        available = true,
                        versionName = "1.1.0",
                        versionCode = 2,
                        downloadUrl = "http://downloads.example.test/cnbapp.apk",
                        sha256 = "not-a-sha256",
                    ),
                ),
                MemoryGrantStore(),
                currentVersionCode = 1,
            ).check()
        }
    }

    private class FakeUpdateApi(
        private val response: UpdateCheckResponse,
    ) : UpdateApiService {
        var lastAppId: String? = null
        var lastRequest: UpdateCheckRequest? = null

        override suspend fun check(
            appId: String,
            authorization: String?,
            request: UpdateCheckRequest,
        ): UpdateCheckResponse {
            lastAppId = appId
            lastRequest = request
            return response
        }
    }

    private class MemoryGrantStore : UpdateGrantStore {
        override var grantToken: String? = null

        override fun clear() {
            grantToken = null
        }
    }
}
