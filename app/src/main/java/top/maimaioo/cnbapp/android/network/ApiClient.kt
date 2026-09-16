package top.maimaioo.cnbapp.android.network

import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.auth.OAuthManager
import top.maimaioo.cnbapp.android.data.local.TokenStore
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Authenticator
import okhttp3.Response
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import okhttp3.MediaType.Companion.toMediaType
import java.util.concurrent.TimeUnit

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

    fun create(tokenStore: TokenStore): CNBApiService {
        val oauthManager = OAuthManager(tokenStore)
        val authenticator = Authenticator { _, response ->
            val failedToken = response.request.header("Authorization")
                ?.removePrefix("Bearer ")
                ?.takeIf(String::isNotBlank)
                ?: return@Authenticator null

            if (responseCount(response) >= 2) {
                if (tokenStore.accessToken == failedToken) tokenStore.clearCredentials()
                return@Authenticator null
            }

            val currentToken = tokenStore.accessToken
            if (!currentToken.isNullOrBlank() && currentToken != failedToken) {
                return@Authenticator response.request.newBuilder()
                    .header("Authorization", "Bearer $currentToken")
                    .build()
            }

            val refreshed = oauthManager.refreshTokenBlocking()?.accessToken ?: return@Authenticator null
            response.request.newBuilder()
                .header("Authorization", "Bearer $refreshed")
                .build()
        }

        val logging = HttpLoggingInterceptor().apply {
            redactHeader("Authorization")
            level = if (BuildConfig.DEBUG) {
                HttpLoggingInterceptor.Level.BODY
            } else {
                HttpLoggingInterceptor.Level.NONE
            }
        }

        val okHttpClient = OkHttpClient.Builder()
            .addInterceptor(authInterceptor(tokenStore, oauthManager))
            .authenticator(authenticator)
            .addInterceptor(logging)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

        return Retrofit.Builder()
            .baseUrl(BuildConfig.CNB_API_BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(json.asConverterFactory(contentType))
            .build()
            .create(CNBApiService::class.java)
    }

    private fun authInterceptor(tokenStore: TokenStore, oauthManager: OAuthManager): Interceptor =
        Interceptor { chain ->
            val storedToken = tokenStore.accessToken
            val token = if (
                !storedToken.isNullOrBlank() &&
                tokenStore.expiresAtMillis > 0L &&
                tokenStore.expiresAtMillis <= System.currentTimeMillis()
            ) {
                oauthManager.refreshTokenBlocking()?.accessToken
            } else {
                storedToken
            }
            val request = if (!token.isNullOrBlank()) {
                chain.request().newBuilder().header("Authorization", "Bearer $token").build()
            } else {
                chain.request()
            }
            chain.proceed(request)
        }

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
