package club.sshnuke.cnbapp.auth

import android.content.Context
import android.content.Intent
import android.net.Uri
import club.sshnuke.cnbapp.BuildConfig
import club.sshnuke.cnbapp.data.local.TokenStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * CNB OAuth 2.0 授权管理器。
 * 负责：构建授权链接、用 code 换取 access_token、刷新/撤销令牌。
 */
class OAuthManager(private val tokenStore: TokenStore) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    /** 生成带随机 state 的授权链接 */
    fun buildAuthUrl(state: String = UUID.randomUUID().toString()): String {
        val redirect = Uri.encode(BuildConfig.CNB_OAUTH_REDIRECT_URI)
        return "${BuildConfig.CNB_WEB_BASE_URL}/oauth2/auth" +
            "?response_type=code" +
            "&client_id=${BuildConfig.CNB_OAUTH_CLIENT_ID}" +
            "&redirect_uri=$redirect" +
            "&state=$state"
    }

    /** 在系统浏览器中打开授权页面 */
    fun openAuthPage(context: Context, state: String = UUID.randomUUID().toString()) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(buildAuthUrl(state)))
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /**
     * 解析回调 intent 中的授权 code。
     * 返回 null 表示回调无效（如用户取消）。
     */
    fun parseCallback(intent: Intent?): String? {
        intent ?: return null
        val uri = intent.data ?: return null
        val code = uri.getQueryParameter("code") ?: return null
        return code
    }

    /** 使用授权 code 换取 access_token，并持久化 */
    suspend fun exchangeCode(code: String): TokenResponse = withContext(Dispatchers.IO) {
        val body = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", BuildConfig.CNB_OAUTH_REDIRECT_URI)
            .build()

        val request = Request.Builder()
            .url("${BuildConfig.CNB_WEB_BASE_URL}/oauth2/token")
            .header(
                "Authorization",
                "Basic " + android.util.Base64.encodeToString(
                    "${BuildConfig.CNB_OAUTH_CLIENT_ID}:${BuildConfig.CNB_OAUTH_CLIENT_SECRET}".toByteArray(),
                    android.util.Base64.NO_WRAP
                )
            )
            .post(body)
            .build()

        client.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw RuntimeException("OAuth 换取令牌失败: HTTP ${resp.code} - $text")
            }
            val json = JSONObject(text)
            val token = TokenResponse(
                accessToken = json.optString("access_token"),
                refreshToken = json.optString("refresh_token"),
                expiresIn = json.optLong("expires_in", 28800),
                tokenType = json.optString("token_type", "bearer"),
                scope = json.optString("scope")
            )
            saveToken(token)
            token
        }
    }

    /** 使用 refresh_token 刷新令牌 */
    suspend fun refreshToken(): TokenResponse? = withContext(Dispatchers.IO) {
        val refresh = tokenStore.refreshToken ?: return@withContext null
        val body = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", refresh)
            .build()

        val request = Request.Builder()
            .url("${BuildConfig.CNB_WEB_BASE_URL}/oauth2/token")
            .header(
                "Authorization",
                "Basic " + android.util.Base64.encodeToString(
                    "${BuildConfig.CNB_OAUTH_CLIENT_ID}:${BuildConfig.CNB_OAUTH_CLIENT_SECRET}".toByteArray(),
                    android.util.Base64.NO_WRAP
                )
            )
            .post(body)
            .build()

        client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext null
            val json = JSONObject(resp.body?.string().orEmpty())
            val token = TokenResponse(
                accessToken = json.optString("access_token"),
                refreshToken = json.optString("refresh_token", refresh),
                expiresIn = json.optLong("expires_in", 28800),
                tokenType = json.optString("token_type", "bearer"),
                scope = json.optString("scope")
            )
            saveToken(token)
            token
        }
    }

    /** 撤销令牌并清空本地存储 */
    suspend fun revoke() = withContext(Dispatchers.IO) {
        val token = tokenStore.accessToken
        if (!token.isNullOrBlank()) {
            val body = FormBody.Builder()
                .add("token", token)
                .add("client_id", BuildConfig.CNB_OAUTH_CLIENT_ID)
                .add("client_secret", BuildConfig.CNB_OAUTH_CLIENT_SECRET)
                .build()
            val request = Request.Builder()
                .url("${BuildConfig.CNB_WEB_BASE_URL}/oauth2/revoke")
                .post(body)
                .build()
            runCatching { client.newCall(request).execute() }
        }
        tokenStore.clear()
    }

    private fun saveToken(token: TokenResponse) {
        tokenStore.accessToken = token.accessToken
        tokenStore.refreshToken = token.refreshToken
        tokenStore.expiresAt = System.currentTimeMillis() + token.expiresIn * 1000
    }
}

@Serializable
data class TokenResponse(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("expires_in") val expiresIn: Long,
    @SerialName("token_type") val tokenType: String,
    val scope: String
)
