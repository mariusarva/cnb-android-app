package top.maimaioo.cnbapp.android.network

import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.auth.OAuthManager
import top.maimaioo.cnbapp.android.data.local.TokenStore
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Authenticator
import okhttp3.Response
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import okhttp3.MediaType.Companion.toMediaType
import java.util.concurrent.TimeUnit
import java.io.IOException

/**
 * 网络客户端工厂。创建带鉴权拦截器与日志的 Retrofit 实例。
 */
object ApiClient {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    private val contentType = "application/json; charset=utf-8".toMediaType()

    fun create(tokenStore: TokenStore, oauthManager: OAuthManager): CNBApiService = Retrofit.Builder()
        .baseUrl(BuildConfig.CNB_API_BASE_URL)
        .client(createHttpClient(tokenStore, oauthManager))
        .addConverterFactory(json.asConverterFactory(contentType))
        .build()
        .create(CNBApiService::class.java)

    /** 附件请求复用令牌刷新，但只向受信任的 CNB 附件地址发送凭据。 */
    fun createContentHttpClient(tokenStore: TokenStore, oauthManager: OAuthManager): OkHttpClient =
        createHttpClient(tokenStore, oauthManager, contentOnly = true)

    private fun createHttpClient(tokenStore: TokenStore, oauthManager: OAuthManager,
        contentOnly: Boolean = false): OkHttpClient {
        val authenticator = Authenticator { _, response ->
            val requestIdentity = response.request.tag(AccountRequestGeneration::class.java)
            val requestGeneration = requestIdentity?.value
            if (requestGeneration != null && requestGeneration != oauthManager.accountGeneration.value) {
                return@Authenticator null
            }
            val failedToken = response.request.header("Authorization")
                ?.removePrefix("Bearer ")
                ?.takeIf(String::isNotBlank)
                ?: return@Authenticator null

            if (responseCount(response) >= 2) {
                return@Authenticator null
            }

            val currentToken = tokenStore.accessToken
            if (!currentToken.isNullOrBlank() && currentToken != failedToken) {
                if (requestGeneration != null && requestGeneration != oauthManager.accountGeneration.value) return@Authenticator null
                return@Authenticator response.request.newBuilder()
                    .header("Authorization", "Bearer $currentToken")
                    .build()
            }

            val refreshed = oauthManager.refreshTokenBlocking(
                expectedAccessToken = failedToken,
                expectedRefreshVersion = requestIdentity?.refreshVersion,
            )?.accessToken ?: return@Authenticator null
            if (requestGeneration != null && requestGeneration != oauthManager.accountGeneration.value) return@Authenticator null
            response.request.newBuilder()
                .header("Authorization", "Bearer $refreshed")
                .build()
        }

        return OkHttpClient.Builder().apply {
            addInterceptor(DiagnosticInterceptor(if (contentOnly) "content-image" else "cnb-api"))
        }
            .addInterceptor { chain ->
                if (contentOnly && !top.maimaioo.cnbapp.android.utils.isAuthenticatedContentUrl(chain.request().url.toString())) {
                    chain.proceed(chain.request().newBuilder().removeHeader("Authorization").build())
                } else {
                    authInterceptor(tokenStore, oauthManager).intercept(chain)
                }
            }
            .addInterceptor { chain ->
                val request = chain.request()
                if (!contentOnly && request.header("Accept") == null) {
                    chain.proceed(
                        request.newBuilder()
                            .header("Accept", "application/vnd.cnb.api+json")
                            .build()
                    )
                } else {
                    chain.proceed(request)
                }
            }
            .authenticator(authenticator)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

    }

    private fun authInterceptor(tokenStore: TokenStore, oauthManager: OAuthManager): Interceptor =
        Interceptor { chain ->
            val generation = oauthManager.accountGeneration.value
            val storedToken = tokenStore.accessToken
            val token = if (
                !storedToken.isNullOrBlank() &&
                tokenStore.expiresAtMillis > 0L &&
                tokenStore.expiresAtMillis <= System.currentTimeMillis()
            ) {
                oauthManager.refreshTokenBlocking(expectedAccessToken = storedToken)?.accessToken ?: storedToken
            } else {
                storedToken
            }
            if (generation != oauthManager.accountGeneration.value) throw IOException("Account session changed")
            val request = chain.request().newBuilder()
                .tag(AccountRequestGeneration::class.java, AccountRequestGeneration(generation, oauthManager.tokenRefreshVersion))
            if (!token.isNullOrBlank()) request.header("Authorization", "Bearer $token")
            chain.proceed(request.build())
        }

    private class AccountRequestGeneration(val value: Long, val refreshVersion: Long)

    private fun responseCount(response: Response): Int {
        var count = 1
        var prior = response.priorResponse
        while (prior != null) {
            count += 1
            prior = prior.priorResponse
        }
        return count
    }
}
