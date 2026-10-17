package top.maimaioo.cnbapp.android.network

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.auth.AccountSessionProvider
import top.maimaioo.cnbapp.android.auth.AccountSessionException
import top.maimaioo.cnbapp.android.auth.InstallationIdProvider
import top.maimaioo.cnbapp.android.data.model.HomeMutation
import top.maimaioo.cnbapp.android.data.model.HomeMutationResult
import top.maimaioo.cnbapp.android.data.model.HomeRemoteState
import top.maimaioo.cnbapp.android.data.model.HomeSyncErrorBody

sealed interface HomeReadResult {
    data class Snapshot(val state: HomeRemoteState) : HomeReadResult
    data class Unchanged(val revision: Long) : HomeReadResult
}

sealed interface HomeEvent {
    data object Connected : HomeEvent
    data class Changed(val revision: Long) : HomeEvent
}

/** 只保留固定错误码与经过校验的快照，不保留原始描述、响应或凭据。 */
class HomeSyncFailure(
    val status: Int,
    val code: String,
    val state: HomeRemoteState? = null,
    val conflictPaths: List<String> = emptyList(),
    val retryAfterSeconds: Long? = null,
) : IOException("首页同步请求未完成")

interface HomeSyncTransport {
    suspend fun read(knownRevision: Long? = null): HomeReadResult
    suspend fun mutate(request: HomeMutation): HomeMutationResult
    suspend fun events(receive: (HomeEvent) -> Unit)
}

/** 独立连接池，不携带 CNB token；短请求和 SSE 分别设置超时，均禁止重定向。 */
class HomeSyncClient(
    private val sessions: AccountSessionProvider,
    private val installation: InstallationIdProvider,
    baseUrl: String = BuildConfig.CNB_AUTH_SERVICE_BASE_URL,
    private val appId: String = BuildConfig.CNB_APP_ID,
    clientBuilder: OkHttpClient.Builder = OkHttpClient.Builder(),
) : HomeSyncTransport {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
    private val base = baseUrl.toHttpUrl().also {
        require(it.isHttps && it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null)
    }
    private val endpoint = base.newBuilder().addPathSegments("v1/apps").addPathSegment(appId)
        .addPathSegments("preferences/home").build()
    private val client = clientBuilder.followRedirects(false).followSslRedirects(false)
        .addInterceptor { chain ->
            val url = chain.request().url
            if (url.scheme != base.scheme || url.host != base.host || url.port != base.port ||
                !url.encodedPath.startsWith(endpoint.encodedPath)) throw IOException("同步服务地址不可信")
            chain.proceed(chain.request())
        }
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS).callTimeout(40, TimeUnit.SECONDS).build()
    private val streamClient = client.newBuilder().readTimeout(45, TimeUnit.SECONDS).callTimeout(0, TimeUnit.SECONDS).build()

    override suspend fun read(knownRevision: Long?): HomeReadResult = authorized { token ->
        val url = endpoint.newBuilder().apply { knownRevision?.let { addQueryParameter("known_revision", it.toString()) } }.build()
        client.newCall(request(url, token).get().build()).await().use { response ->
            val payload = successBody(response)
            val objectValue = json.parseToJsonElement(payload).jsonObject
            if (objectValue["changed"]?.jsonPrimitive?.booleanOrNull == false) {
                val revision = objectValue["revision"]?.jsonPrimitive?.longOrNull
                require(knownRevision != null && revision == knownRevision)
                HomeReadResult.Unchanged(knownRevision)
            } else HomeReadResult.Snapshot(json.decodeFromString<HomeRemoteState>(payload).validated())
        }
    }

    override suspend fun mutate(request: HomeMutation): HomeMutationResult = authorized { token ->
        val body = json.encodeToString(request)
        require(body.toByteArray(Charsets.UTF_8).size <= 65_536)
        client.newCall(request(endpoint, token).patch(body.toRequestBody("application/json".toMediaType())).build())
            .await().use { response ->
                json.decodeFromString<HomeMutationResult>(successBody(response)).also {
                    it.state.validated(); require(it.appliedRevision in 1..it.state.revision)
                }
            }
    }

    override suspend fun events(receive: (HomeEvent) -> Unit) = authorized { token ->
        val url = endpoint.newBuilder().addPathSegment("events").build()
        val call = streamClient.newCall(request(url, token).header("Accept", "text/event-stream").get().build())
        suspendCancellableCoroutine<Unit> { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use {
                            if (!response.isSuccessful) throw failure(response)
                            require(response.header("Content-Type").orEmpty().startsWith("text/event-stream"))
                            receive(HomeEvent.Connected)
                            val source = requireNotNull(response.body).source()
                            val parser = HomeEventParser()
                            while (continuation.isActive && !source.exhausted()) {
                                val line = source.readUtf8LineStrict(8192)
                                parser.line(line)?.let { event ->
                                    if (event.first == "home_session_closed") {
                                        val error = json.parseToJsonElement(event.second).jsonObject["error"]?.jsonPrimitive?.content
                                        throw HomeSyncFailure(if (error == "invalid_account_session") 401 else 503,
                                            if (error == "invalid_account_session") "invalid_account_session" else "service_unavailable")
                                    }
                                    if (event.first == "home_preferences_changed") {
                                        val revision = json.parseToJsonElement(event.second).jsonObject["revision"]?.jsonPrimitive?.longOrNull
                                        if (revision != null && revision in 0..top.maimaioo.cnbapp.android.data.model.MAX_HOME_REVISION)
                                            receive(HomeEvent.Changed(revision))
                                    }
                                }
                            }
                        }
                        if (continuation.isActive) continuation.resume(Unit)
                    } catch (error: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
                }
            })
        }
    }

    private suspend fun <T> authorized(block: suspend (String) -> T): T {
        val generation = sessions.accountGeneration.value
        for (attempt in 0..1) {
            val session = sessions.requireAccountSession(forceRefresh = attempt == 1)
            if (sessions.accountGeneration.value != generation) throw AccountSessionException.SignedOut()
            try {
                return block(session.token).also {
                    if (sessions.accountGeneration.value != generation) throw AccountSessionException.SignedOut()
                }
            } catch (error: HomeSyncFailure) {
                if (error.status != 401 || attempt == 1) throw error
            }
        }
        error("账号会话暂不可用")
    }

    private fun request(url: HttpUrl, token: String) = Request.Builder().url(url)
        .header("Authorization", "Bearer $token").header("X-App-ID", appId)
        .header("X-Installation-ID", installation.getOrCreate())

    private fun successBody(response: Response): String {
        if (!response.isSuccessful) throw failure(response)
        return requireNotNull(response.body).source().let { source ->
            require(!source.request(4_194_305)) { "同步快照过大" }
            source.readUtf8()
        }
    }

    private fun failure(response: Response): HomeSyncFailure {
        val body = runCatching {
            val source = response.body?.source() ?: return@runCatching null
            if (source.request(4_194_305)) return@runCatching null
            json.decodeFromString<HomeSyncErrorBody>(source.readUtf8())
        }.getOrNull()
        val state = body?.state?.let { runCatching { it.validated() }.getOrNull() }
        return HomeSyncFailure(response.code, body?.error.orEmpty(), state, body?.conflictPaths.orEmpty(),
            response.header("Retry-After")?.toLongOrNull()?.coerceIn(1, 86_400))
    }
}

/** 注释心跳不生成事件；限制事件长度，避免错误服务无限累积正文。 */
internal class HomeEventParser {
    private var event = ""
    private var data = ""
    fun line(line: String): Pair<String, String>? {
        if (line.isEmpty()) {
            val result = if (data.isNotEmpty()) event to data else null
            event = ""; data = ""
            return result
        }
        if (line.startsWith("event:")) event = line.substringAfter(':').trimStart()
        if (line.startsWith("data:")) {
            data += (if (data.isEmpty()) "" else "\n") + line.substringAfter(':').trimStart()
            require(data.length <= 8192)
        }
        return null
    }
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }
        override fun onResponse(call: Call, response: Response) {
            continuation.resume(response) { response.close() }
        }
    })
}
