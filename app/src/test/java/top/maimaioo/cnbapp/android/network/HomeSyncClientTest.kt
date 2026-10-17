package top.maimaioo.cnbapp.android.network

import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import top.maimaioo.cnbapp.android.auth.AccountSessionProvider
import top.maimaioo.cnbapp.android.auth.InstallationIdProvider
import top.maimaioo.cnbapp.android.auth.StoredAccountSession
import top.maimaioo.cnbapp.android.data.model.HomeMutation
import top.maimaioo.cnbapp.android.data.model.HomeRemoteState

/** 后端共享样例逐项通过真实 HTTP 编解码；拦截传输，不访问生产服务。 */
class HomeSyncClientTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val fixture = json.parseToJsonElement(javaClass.classLoader!!.getResource("home-preferences-v1.json")!!.readText()).jsonObject
    private class Sessions : AccountSessionProvider {
        override val accountGeneration = MutableStateFlow(1L)
        override val isLoggedIn = true
        var refreshes = 0
        override suspend fun requireAccountSession(forceRefresh: Boolean): StoredAccountSession {
            if (forceRefresh) refreshes++
            return StoredAccountSession(if (forceRefresh) "renewed-session" else "account-session", Long.MAX_VALUE)
        }
    }
    private val installation = object : InstallationIdProvider { override fun getOrCreate() = "example-installation-id" }
    private fun response(request: Request, code: Int, body: String, contentType: String = "application/json") = Response.Builder()
        .request(request).code(code).message("fixture").protocol(Protocol.HTTP_1_1)
        .header("Content-Type", contentType).body(body.toResponseBody(contentType.toMediaType())).build()

    @Test fun sharedFixturePreservesWireFormatStateAndErrorSemantics() = runBlocking {
        for (value in fixture.getValue("sequence").jsonArray) {
            val item = value.jsonObject
            if (item["token"] != null || item["name"]?.jsonPrimitive?.content == "unsupported_schema") continue
            val status = item.getValue("status").jsonPrimitive.int
            val expectedState = item["state"]?.jsonPrimitive?.content?.let { fixture.getValue("states").jsonObject.getValue(it) }
            val body = when {
                item["body"] != null -> item.getValue("body").toString()
                status != 200 -> buildJsonObject {
                    put("error", item.getValue("error")); put("error_description", "fixture"); put("trace_id", "trace")
                    expectedState?.let { put("state", it) }
                    item["conflict_paths"]?.let { put("conflict_paths", it) }
                }.toString()
                item["applied_revision"] != null -> buildJsonObject {
                    put("applied_revision", item.getValue("applied_revision")); put("state", expectedState!!)
                }.toString()
                item["changed"] != null -> JsonObject(expectedState!!.jsonObject + ("changed" to item.getValue("changed"))).toString()
                else -> expectedState!!.toString()
            }
            var captured: Request? = null
            val client = HomeSyncClient(Sessions(), installation, "https://auth.example/", "cnb-android-app",
                OkHttpClient.Builder().addInterceptor { chain ->
                    captured = chain.request()
                    response(chain.request(), status, body)
                })
            val mutation = item["request"]?.let { json.decodeFromJsonElement<HomeMutation>(it) }
            try {
                if (mutation != null) {
                    val result = client.mutate(mutation)
                    assertEquals(item.getValue("applied_revision").jsonPrimitive.long, result.appliedRevision)
                    assertEquals(json.decodeFromJsonElement<HomeRemoteState>(expectedState!!), result.state)
                } else {
                    val query = item.getValue("query").jsonPrimitive.content
                    val known = query.substringAfter("?known_revision=", "").toLongOrNull()
                    val result = client.read(known)
                    if (expectedState != null) assertEquals(json.decodeFromJsonElement<HomeRemoteState>(expectedState), (result as HomeReadResult.Snapshot).state)
                    else assertEquals(4L, (result as HomeReadResult.Unchanged).revision)
                }
                assertEquals(200, status)
            } catch (failure: HomeSyncFailure) {
                assertEquals(status, failure.status)
                assertEquals(item.getValue("error").jsonPrimitive.content, failure.code)
                if (expectedState != null) assertEquals(json.decodeFromJsonElement<HomeRemoteState>(expectedState), failure.state)
            }
            val request = requireNotNull(captured)
            assertEquals("Bearer account-session", request.header("Authorization"))
            assertEquals("cnb-android-app", request.header("X-App-ID"))
            assertEquals("example-installation-id", request.header("X-Installation-ID"))
            assertEquals("/v1/apps/cnb-android-app/preferences/home", request.url.encodedPath)
            assertNull(request.url.queryParameter("access_token"))
            if (mutation != null) {
                val buffer = Buffer(); request.body!!.writeTo(buffer)
                assertEquals(item.getValue("request"), json.parseToJsonElement(buffer.readUtf8()))
            }
        }
    }

    @Test fun unauthorizedRefreshesOnceAndRetriesExactMutationBody() = runBlocking {
        val sessions = Sessions()
        val bodies = mutableListOf<String>()
        val tokens = mutableListOf<String?>()
        val mutation = json.decodeFromJsonElement<HomeMutation>(fixture.getValue("sequence").jsonArray[2].jsonObject.getValue("request"))
        val client = HomeSyncClient(sessions, installation, "https://auth.example/", "cnb-android-app", OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val buffer = Buffer(); request.body!!.writeTo(buffer); bodies.add(buffer.readUtf8()); tokens.add(request.header("Authorization"))
            if (bodies.size == 1) response(request, 401, "{\"error\":\"invalid_account_session\"}")
            else response(request, 200, "{\"applied_revision\":2,\"state\":${fixture.getValue("states").jsonObject.getValue("pinned")}}")
        })
        client.mutate(mutation)
        assertEquals(1, sessions.refreshes)
        assertEquals(bodies[0], bodies[1])
        assertEquals(listOf("Bearer account-session", "Bearer renewed-session"), tokens)
    }

    @Test fun redirectIsReturnedWithoutLeakingSessionAndUnsafeBaseIsRejected() = runBlocking {
        val client = HomeSyncClient(Sessions(), installation, "https://auth.example/", "cnb-android-app", OkHttpClient.Builder().addInterceptor { chain ->
            response(chain.request(), 302, "").newBuilder().header("Location", "https://other.example/").build()
        })
        try { client.read(); fail() } catch (error: HomeSyncFailure) { assertEquals(302, error.status) }
        for (url in listOf("http://auth.example/", "https://user:pass@auth.example/", "https://auth.example/?token=x")) {
            assertThrows(IllegalArgumentException::class.java) { HomeSyncClient(Sessions(), installation, url, "cnb-android-app") }
        }
    }

    @Test fun sseHeartbeatAndRevisionRemainHints() = runBlocking {
        val events = mutableListOf<HomeEvent>()
        val client = HomeSyncClient(Sessions(), installation, "https://auth.example/", "cnb-android-app", OkHttpClient.Builder().addInterceptor { chain ->
            response(chain.request(), 200, ": heartbeat\n\nevent: home_preferences_changed\ndata: {\"revision\":4}\n\n", "text/event-stream")
        })
        client.events(events::add)
        assertEquals(listOf(HomeEvent.Connected, HomeEvent.Changed(4)), events)
        val parser = HomeEventParser()
        assertNull(parser.line(": heartbeat")); assertNull(parser.line(""))
        assertNull(parser.line("event: home_session_closed"))
        assertNull(parser.line("data: {\"error\":\"invalid_account_session\"}"))
        assertEquals("home_session_closed", parser.line("")!!.first)
    }

    @Test fun revokedSseSessionRenewsOnlyOnceAndCannotStayHealthy() = runBlocking {
        val sessions = Sessions()
        var attempts = 0
        val client = HomeSyncClient(sessions, installation, "https://auth.example/", "cnb-android-app", OkHttpClient.Builder().addInterceptor { chain ->
            attempts++
            response(chain.request(), 200, "event: home_session_closed\ndata: {\"error\":\"invalid_account_session\"}\n\n", "text/event-stream")
        })
        try { client.events { }; fail() } catch (error: HomeSyncFailure) { assertEquals(401, error.status) }
        assertEquals(2, attempts)
        assertEquals(1, sessions.refreshes)
    }

    @Test fun rateLimitPreservesRetryAfterWithoutExposingServerDescription() = runBlocking {
        val client = HomeSyncClient(Sessions(), installation, "https://auth.example/", "cnb-android-app", OkHttpClient.Builder().addInterceptor { chain ->
            response(chain.request(), 429, "{\"error\":\"rate_limited\",\"error_description\":\"private/repo account-session\"}")
                .newBuilder().header("Retry-After", "30").build()
        })
        try { client.read(); fail() } catch (error: HomeSyncFailure) {
            assertEquals(30L, error.retryAfterSeconds)
            assertFalse(error.toString().contains("private/repo"))
            assertFalse(error.toString().contains("account-session"))
        }
    }

    @Test fun invalidSchemaAndMalformedSnapshotsNeverBecomeEmptyPreferences() = runBlocking {
        val invalid = fixture.getValue("states").jsonObject.getValue("empty").jsonObject.toMutableMap()
        invalid["schema_version"] = JsonPrimitive(2)
        val client = HomeSyncClient(Sessions(), installation, "https://auth.example/", "cnb-android-app", OkHttpClient.Builder().addInterceptor { chain ->
            response(chain.request(), 200, JsonObject(invalid).toString())
        })
        try { client.read(); fail() } catch (_: IllegalArgumentException) { }
    }
}
