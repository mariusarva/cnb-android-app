package top.maimaioo.cnbapp.android.network

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import top.maimaioo.cnbapp.android.BuildConfig

object UpdateApiClient {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    fun create(): UpdateApiService = create(
        BuildConfig.CNB_UPDATE_API_BASE_URL,
        BuildConfig.CNB_AUTH_SERVICE_BASE_URL,
    )

    internal fun create(
        updateBaseUrl: String,
        accountSessionBaseUrl: String,
        clientBuilder: OkHttpClient.Builder = OkHttpClient.Builder(),
    ): UpdateApiService = Retrofit.Builder()
        .baseUrl(updateBaseUrl)
        .client(createHttpClient(updateBaseUrl, accountSessionBaseUrl, clientBuilder))
        .addConverterFactory(json.asConverterFactory("application/json; charset=utf-8".toMediaType()))
        .build()
        .create(UpdateApiService::class.java)

    /** Alpha 账号会话只发送给签发它的源，禁止重定向；Release 请求由仓库明确保持匿名。 */
    internal fun createHttpClient(
        updateBaseUrl: String,
        accountSessionBaseUrl: String,
        clientBuilder: OkHttpClient.Builder = OkHttpClient.Builder(),
    ): OkHttpClient {
        val updateOrigin = updateBaseUrl.toHttpUrl()
        val sessionOrigin = runCatching { accountSessionBaseUrl.toHttpUrl() }.getOrNull()
        val sessionGuard = Interceptor { chain ->
            val request = chain.request()
            if (request.header("Authorization") != null &&
                (sessionOrigin == null || !isSafeSessionOrigin(updateOrigin, sessionOrigin) ||
                    !request.url.hasSameOrigin(updateOrigin))
            ) {
                throw IOException("账号会话服务与更新服务配置不一致")
            }
            chain.proceed(request)
        }
        clientBuilder.interceptors().add(0, sessionGuard)
        return clientBuilder
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor(DiagnosticInterceptor("update-api"))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private fun isSafeSessionOrigin(update: HttpUrl, session: HttpUrl): Boolean =
        update.isHttps && session.isHttps && update.hasSameOrigin(session) &&
            update.username.isEmpty() && update.password.isEmpty() &&
            session.username.isEmpty() && session.password.isEmpty()

    private fun HttpUrl.hasSameOrigin(other: HttpUrl): Boolean =
        scheme == other.scheme && host == other.host && port == other.port
}
