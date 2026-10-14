package top.maimaioo.cnbapp.android.network

import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import top.maimaioo.cnbapp.android.data.model.InstallationRegistrationRequest
import top.maimaioo.cnbapp.android.data.model.InstallationRegistrationResponse
import top.maimaioo.cnbapp.android.data.model.UpdateCheckResponse

/** 共同协议 v1 的真实 Retrofit 序列化与账号会话发送边界。 */
class UpdateApiClientTest {
    @Test
    fun authenticatedClaimHasOnlyAccountSessionHeaderAndInvitationRegistrationBody() = runBlocking {
        val requests = mutableListOf<Request>()
        val service = service(requests, "installation-eligible.json")
        val response = service.registerInstallation(
            appId = "cnb-android-app", appHeader = "cnb-android-app", installationId = "example-installation",
            request = InstallationRegistrationRequest(
                packageName = "top.maimaioo.cnbapp.android", versionCode = 14,
                versionName = "0.1.14-alpha.1", platform = "android", invitationCode = "example-invitation",
            ),
            authorization = "Bearer example-account-session",
        )
        assertTrue(response.isSuccessful)
        assertEquals(listOf("release", "alpha"), response.body()?.eligibleChannels?.map { it.channel })
        val request = requests.single()
        assertEquals("Bearer example-account-session", request.header("Authorization"))
        assertEquals("cnb-android-app", request.header("X-App-ID"))
        assertEquals("example-installation", request.header("X-Installation-ID"))
        assertNull(request.url.queryParameter("invitation_code"))
        val buffer = Buffer()
        request.body!!.writeTo(buffer)
        val payload = Json.parseToJsonElement(buffer.readUtf8()).jsonObject
        assertEquals("example-invitation", payload["invitation_code"]?.jsonPrimitive?.content)
        assertFalse(payload.containsKey("access_token"))
        assertFalse(payload.containsKey("username"))
        assertFalse(payload.containsKey("user_id"))
    }

    @Test
    fun anonymousReleaseOmitsAuthorizationAndHasNoInvitationQuery() = runBlocking {
        val requests = mutableListOf<Request>()
        val service = service(requests, "release-up-to-date.json")
        val response = service.check(
            appId = "cnb-android-app", appHeader = "cnb-android-app", installationId = "example-installation",
            platform = "android", channel = "release", versionCode = 14, abi = "arm64-v8a",
        )
        assertTrue(response.isSuccessful)
        val request = requests.single()
        assertNull(request.header("Authorization"))
        assertNull(request.url.queryParameter("invitation_code"))
        assertNull(request.url.queryParameter("access_token"))
        assertEquals("release", request.url.queryParameter("channel"))
        assertEquals("/v1/apps/cnb-android-app/updates/check", request.url.encodedPath)
    }

    @Test
    fun recoveryRegistrationOmitsLocalInvitationAndAccountIdentity() = runBlocking {
        val requests = mutableListOf<Request>()
        val service = service(requests, "installation-eligible.json")
        service.registerInstallation(
            "cnb-android-app", "cnb-android-app", "new-installation",
            InstallationRegistrationRequest("top.maimaioo.cnbapp.android", 14, "0.1.14-alpha.1", "android"),
            "Bearer example-account-session",
        )
        val buffer = Buffer()
        requests.single().body!!.writeTo(buffer)
        val payload = Json.parseToJsonElement(buffer.readUtf8()).jsonObject
        assertFalse(payload.containsKey("invitation_code"))
        assertFalse(payload.containsKey("account_hash"))
    }

    @Test
    fun sessionCannotBeSentToDifferentHostPortSchemeOrMissingIssuer() {
        for ((update, issuer) in listOf(
            "https://updates.example.test/" to "https://auth.example.test/",
            "https://auth.example.test:8443/" to "https://auth.example.test/",
            "http://auth.example.test/" to "https://auth.example.test/",
            "https://auth.example.test/" to "",
            "https://user:password@auth.example.test/" to "https://auth.example.test/",
        )) {
            var calls = 0
            val client = UpdateApiClient.createHttpClient(update, issuer, terminalClient { calls++ })
            val request = Request.Builder().url(update + "v1/apps/cnb-android-app/installations")
                .header("Authorization", "Bearer example-account-session").build()
            assertThrows(IOException::class.java) { client.newCall(request).execute().close() }
            assertEquals(0, calls)
        }
    }

    @Test
    fun sessionClientCannotSendCredentialsToUrlOutsideConfiguredOrigin() {
        var calls = 0
        val client = UpdateApiClient.createHttpClient(ORIGIN, ORIGIN, terminalClient { calls++ })
        val request = Request.Builder().url("https://other.example.test/v1/apps/cnb-android-app/installations")
            .header("Authorization", "Bearer example-account-session").build()
        assertThrows(IOException::class.java) { client.newCall(request).execute().close() }
        assertEquals(0, calls)
    }

    @Test
    fun authenticatedClientDisablesHttpAndHttpsRedirects() {
        val client = UpdateApiClient.createHttpClient(ORIGIN, ORIGIN)
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
    }

    @Test
    fun anonymousReleaseDoesNotDependOnAccountSessionOriginConfiguration() {
        var calls = 0
        val client = UpdateApiClient.createHttpClient(ORIGIN, "", terminalClient { calls++ })
        client.newCall(Request.Builder().url(ORIGIN + "v1/apps/cnb-android-app/updates/check?channel=release").build())
            .execute().close()
        assertEquals(1, calls)
    }

    @Test
    fun sharedV1FixturesDecodeEligibilityWithoutReleaseDependency() {
        val json = Json { ignoreUnknownKeys = true }
        val eligible = json.decodeFromString<InstallationRegistrationResponse>(fixture("installation-eligible.json"))
        val ineligible = json.decodeFromString<InstallationRegistrationResponse>(fixture("installation-ineligible.json"))
        val noUpdate = json.decodeFromString<UpdateCheckResponse>(fixture("release-up-to-date.json"))
        assertEquals("invitation", eligible.eligibleChannels.single { it.channel == "alpha" }.source)
        assertEquals(listOf("release"), ineligible.eligibleChannels.map { it.channel })
        assertFalse(noUpdate.update.available)
        assertNull(noUpdate.update.release)
    }

    private fun service(requests: MutableList<Request>, fixtureName: String): UpdateApiService =
        UpdateApiClient.create(ORIGIN, ORIGIN, OkHttpClient.Builder().addInterceptor { chain ->
            requests += chain.request()
            okhttp3.Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(fixture(fixtureName).toResponseBody("application/json".toMediaType())).build()
        })

    private fun terminalClient(onCall: () -> Unit): OkHttpClient.Builder = OkHttpClient.Builder().addInterceptor { chain ->
        onCall()
        okhttp3.Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(200).message("OK").body("{}".toResponseBody("application/json".toMediaType())).build()
    }

    private fun fixture(name: String): String = requireNotNull(javaClass.classLoader?.getResource("account-eligibility-v1/$name"))
        .readText()

    private companion object { const val ORIGIN = "https://auth.example.test/" }
}
