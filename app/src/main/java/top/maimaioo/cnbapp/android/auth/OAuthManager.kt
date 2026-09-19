package top.maimaioo.cnbapp.android.auth

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.data.local.OAuthCredentialStore
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import top.maimaioo.cnbapp.android.network.DiagnosticInterceptor
import java.io.IOException
import java.util.concurrent.TimeUnit

data class OAuthConfig(
    val clientId: String,
    val webBaseUrl: String,
)

/**
 * 未注入 client_id 时 BuildConfig 里会保留的占位符。
 * 必须与 app/build.gradle.kts 的 placeholderClientId 保持一致；
 * CI 的 .cnb/verify-apk.sh 也以这个字面量为标志判定「占位符进了包」。
 */
const val PLACEHOLDER_CLIENT_ID = "YOUR_CLIENT_ID"

/**
 * RFC 8628 设备授权响应。
 * 字段名与 CNB `/oauth2/device/auth` 的返回保持一致。
 */
data class DeviceAuthorization(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val verificationUriComplete: String,
    val expiresInSeconds: Long,
    val intervalSeconds: Long,
)

/** 设备授权轮询结果。 */
sealed interface DeviceTokenResult {
    data class Authorized(val token: TokenResponse) : DeviceTokenResult

    /** authorization_pending：用户还没在浏览器里完成授权，继续按 interval 轮询。 */
    data object Pending : DeviceTokenResult

    /** slow_down：轮询太快，需要增大间隔。 */
    data object SlowDown : DeviceTokenResult

    data object AccessDenied : DeviceTokenResult

    data object Expired : DeviceTokenResult

    data class Failed(val error: String, val description: String?) : DeviceTokenResult
}

/** Thrown when required public-client configuration is missing (build-time injection). */
class OAuthConfigurationException(message: String) : IllegalStateException(message)

data class TokenResponse(
    val accessToken: String,
    val refreshToken: String?,
    val expiresIn: Long,
    val tokenType: String,
    val scope: String,
    val idToken: String? = null,
)

class OAuthHttpException(val statusCode: Int) : IllegalStateException("OAuth request failed (HTTP $statusCode)")

/**
 * CNB public-client OAuth 登录，使用 **OAuth 2.0 设备授权模式（RFC 8628）**。
 *
 * 为什么不用 Authorization Code + PKCE：
 *   CNB 的授权服务只面向「已登记回调地址的 Web/桌面应用」；Android 自定义
 *   URI Scheme（`top.maimaioo.cnbapp.android://oauth/callback`）无法稳定被
 *   浏览器回跳，且 `client_secret` 不能内嵌进 APK。
 *   官方 CLI（cnb-cli）用的就是设备授权：它是 public client，直接凭
 *   `client_id` 换令牌，不需要回调地址，也不需要 secret。
 *
 * 流程：
 *   1. `POST /oauth2/device/auth` {client_id} -> device_code / user_code / verification_uri_complete
 *   2. 用户在浏览器打开 verification_uri_complete 完成授权
 *   3. 应用按 interval 轮询 `POST /oauth2/token`
 *      {grant_type=urn:ietf:params:oauth:grant-type:device_code, device_code, client_id}
 *      直到拿到 access_token，或收到 access_denied / expired_token
 *
 * 端点实测（2026-09-19，https://cnb.cool）：
 *   - device/auth 200 + 完整字段；未知 client_id -> 401 invalid_client
 *   - token 轮询未授权 -> 400 authorization_pending（符合 RFC 8628 §3.5）
 *
 * 参考实现：https://cnb.cool/cnb/skills/cnb-api-generate/-/blob/main/client/lib/login.ts
 */
class OAuthManager(
    private val credentialStore: OAuthCredentialStore,
    private val config: OAuthConfig = OAuthConfig(
        clientId = BuildConfig.CNB_OAUTH_CLIENT_ID,
        webBaseUrl = BuildConfig.CNB_WEB_BASE_URL,
    ),
    private val client: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(DiagnosticInterceptor("oauth-http"))
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build(),
) {

    private val json = Json { ignoreUnknownKeys = true }

    init {
        if (config.clientId.isBlank() || config.clientId == PLACEHOLDER_CLIENT_ID) {
            throw OAuthConfigurationException(
                "CNB OAuth client_id 未配置，请通过 CNB_OAUTH_CLIENT_ID 注入后重新打包",
            )
        }
    }

    /** 步骤 1：申请设备码，返回需要在浏览器打开的授权链接。 */
    fun requestDeviceAuthorization(): DeviceAuthorization {
        AppDiagnostics.record(
            "oauth",
            "申请设备授权 POST /oauth2/device/auth; client_id length=${config.clientId.length}, fingerprint=${AppDiagnostics.fingerprint(config.clientId)}",
        )
        val body = FormBody.Builder()
            .add("client_id", config.clientId)
            .build()
        val request = Request.Builder()
            .url(deviceAuthorizationEndpoint())
            .post(body)
            .build()
        client.newCall(request).execute().use { response ->
            val payload = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                AppDiagnostics.record(
                    "oauth",
                    "设备授权 HTTP ${response.code}; error=${oauthErrorCode(payload)}",
                    DiagnosticLevel.ERROR,
                )
                if (response.code == 401) {
                    throw OAuthConfigurationException(
                        "CNB 拒绝了 client_id（HTTP 401 invalid_client）：请在 CNB 侧确认该 client_id 已为上架应用登记",
                    )
                }
                throw OAuthHttpException(response.code)
            }
            AppDiagnostics.record("oauth", "设备授权申请成功; response fields will not be displayed")
            return parseDeviceAuthorization(payload)
        }
    }

    /** 步骤 3 的单词轮询。调用方负责按 interval 循环，并在超时后停止。 */
    fun pollDeviceToken(deviceCode: String): DeviceTokenResult {
        AppDiagnostics.record("oauth", "轮询设备授权令牌 POST /oauth2/token")
        val body = FormBody.Builder()
            .add("grant_type", DEVICE_CODE_GRANT_TYPE)
            .add("device_code", deviceCode)
            .add("client_id", config.clientId)
            .build()
        val request = Request.Builder()
            .url(tokenEndpoint())
            .post(body)
            .build()
        val response = try {
            client.newCall(request).execute()
        } catch (_: IOException) {
            // 网络抖动不应终结整轮轮询，交由调用方下一轮重试
            return DeviceTokenResult.Pending
        }
        response.use {
            val payload = it.body?.string().orEmpty()
            if (it.isSuccessful) {
                AppDiagnostics.record("oauth", "令牌轮询成功; token 已安全保存")
                return DeviceTokenResult.Authorized(parseTokenResponse(payload, fallbackRefreshToken = null))
            }
            val fields = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull()
            val error = fields?.get("error")?.jsonPrimitive?.contentOrNull.orEmpty()
            val description = fields?.get("error_description")?.jsonPrimitive?.contentOrNull
            AppDiagnostics.record(
                "oauth",
                "令牌轮询 HTTP ${it.code}; error=${error.ifBlank { "unknown" }}",
                if (error == "authorization_pending" || error == "slow_down") {
                    DiagnosticLevel.INFO
                } else {
                    DiagnosticLevel.ERROR
                },
            )
            return when (error) {
                "authorization_pending" -> DeviceTokenResult.Pending
                "slow_down" -> DeviceTokenResult.SlowDown
                "access_denied" -> DeviceTokenResult.AccessDenied
                "expired_token", "invalid_grant" -> DeviceTokenResult.Expired
                else -> DeviceTokenResult.Failed(error.ifBlank { "HTTP ${it.code}" }, description)
            }
        }
    }

    /** 授权成功后落盘令牌。 */
    fun persistToken(token: TokenResponse) = saveToken(token)

    suspend fun refreshToken(): TokenResponse? = withContext(Dispatchers.IO) {
        refreshTokenBlocking()
    }

    /** Used by the API authenticator; synchronized on the store to serialize refreshes. */
    fun refreshTokenBlocking(): TokenResponse? = synchronized(credentialStore) {
        val refresh = credentialStore.refreshToken
        if (refresh.isNullOrBlank()) {
            credentialStore.clearCredentials()
            return@synchronized null
        }

        val body = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("client_id", config.clientId)
            .add("refresh_token", refresh)
            .build()
        val request = Request.Builder().url(tokenEndpoint()).post(body).build()
        val response = try {
            client.newCall(request).execute()
        } catch (_: IOException) {
            return@synchronized null
        }

        response.use {
            if (!it.isSuccessful) {
                AppDiagnostics.record("oauth", "刷新令牌 HTTP ${it.code}", DiagnosticLevel.ERROR)
                if (it.code == 400 || it.code == 401 || it.code == 403) {
                    credentialStore.clearCredentials()
                }
                return@synchronized null
            }
            try {
                AppDiagnostics.record("oauth", "刷新令牌成功")
                parseTokenResponse(it.body?.string().orEmpty(), fallbackRefreshToken = refresh)
                    .also(::saveToken)
            } catch (_: Exception) {
                credentialStore.clearCredentials()
                null
            }
        }
    }

    /** Best-effort revocation. Local credentials are always removed, even if CNB is unavailable. */
    suspend fun revoke() = withContext(Dispatchers.IO) {
        val tokens = synchronized(credentialStore) {
            credentialStore.accessToken to credentialStore.refreshToken
                .also { credentialStore.clear() }
        }
        for ((token, hint) in listOf(tokens.first to "access_token", tokens.second to "refresh_token")) {
            if (token.isNullOrBlank()) continue
            val body = FormBody.Builder()
                .add("client_id", config.clientId)
                .add("token", token)
                .add("token_type_hint", hint)
                .build()
            val request = Request.Builder()
                .url(revokeEndpoint())
                .post(body)
                .build()
            try {
                client.newCall(request).execute().use { response ->
                    AppDiagnostics.record("oauth", "撤销令牌 HTTP ${response.code}")
                }
            } catch (_: IOException) {
                // Local logout is complete even if server-side revocation is unavailable.
            }
        }
    }

    private fun parseDeviceAuthorization(payload: String): DeviceAuthorization {
        val fields = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrElse {
            throw IllegalStateException("CNB 返回了无法解析的设备授权响应")
        }
        fun string(name: String): String? = fields[name]?.jsonPrimitive?.contentOrNull
        val deviceCode = string("device_code")?.takeIf(String::isNotBlank)
            ?: throw IllegalStateException("CNB 设备授权响应缺少 device_code")
        val userCode = string("user_code")?.takeIf(String::isNotBlank)
            ?: throw IllegalStateException("CNB 设备授权响应缺少 user_code")
        val verificationUri = string("verification_uri")?.takeIf(String::isNotBlank)
            ?: throw IllegalStateException("CNB 设备授权响应缺少 verification_uri")
        val expiresIn = fields["expires_in"]?.jsonPrimitive?.longOrNull ?: DEFAULT_DEVICE_CODE_TTL_SECONDS
        // RFC 8628 §3.2 允许省略 interval，缺省按 5 秒
        val interval = fields["interval"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0 }
            ?: DEFAULT_POLL_INTERVAL_SECONDS
        return DeviceAuthorization(
            deviceCode = deviceCode,
            userCode = userCode,
            verificationUri = verificationUri,
            // CNB 实测返回 verification_uri_complete，兜底用 verification_uri + user_code 拼
            verificationUriComplete = string("verification_uri_complete")?.takeIf(String::isNotBlank)
                ?: "$verificationUri?user_code=$userCode",
            expiresInSeconds = expiresIn,
            intervalSeconds = interval,
        )
    }

    private fun parseTokenResponse(body: String, fallbackRefreshToken: String?): TokenResponse {
        val fields = try {
            json.parseToJsonElement(body).jsonObject
        } catch (_: Exception) {
            throw IllegalStateException("CNB returned an invalid OAuth token response")
        }
        fun string(name: String): String? = fields[name]?.jsonPrimitive?.contentOrNull
        val accessToken = string("access_token")?.takeIf(String::isNotBlank)
            ?: throw IllegalStateException("CNB token response did not contain an access token")
        val expiresIn = fields["expires_in"]?.jsonPrimitive?.longOrNull ?: DEFAULT_TOKEN_TTL_SECONDS
        if (expiresIn <= 0L) throw IllegalStateException("CNB token response contained an invalid expiry")
        return TokenResponse(
            accessToken = accessToken,
            refreshToken = string("refresh_token")?.takeIf(String::isNotBlank) ?: fallbackRefreshToken,
            expiresIn = expiresIn,
            tokenType = string("token_type")?.ifBlank { "bearer" } ?: "bearer",
            scope = string("scope").orEmpty(),
            idToken = string("id_token")?.takeIf(String::isNotBlank),
        )
    }

    private fun oauthErrorCode(body: String): String = runCatching {
        json.parseToJsonElement(body).jsonObject["error"]?.jsonPrimitive?.contentOrNull
    }.getOrNull()?.takeIf(String::isNotBlank) ?: "unknown"

    private fun saveToken(token: TokenResponse) {
        credentialStore.accessToken = token.accessToken
        credentialStore.refreshToken = token.refreshToken
        credentialStore.expiresAtMillis = System.currentTimeMillis() + token.expiresIn * 1_000L
    }

    private fun deviceAuthorizationEndpoint() = "${config.webBaseUrl.trimEnd('/')}/oauth2/device/auth"

    private fun tokenEndpoint() = "${config.webBaseUrl.trimEnd('/')}/oauth2/token"

    private fun revokeEndpoint() = "${config.webBaseUrl.trimEnd('/')}/oauth2/revoke"

    companion object {
        /** RFC 8628 §3.4 规定的 device_code grant 类型。 */
        const val DEVICE_CODE_GRANT_TYPE = "urn:ietf:params:oauth:grant-type:device_code"

        const val DEFAULT_DEVICE_CODE_TTL_SECONDS = 600L
        const val DEFAULT_POLL_INTERVAL_SECONDS = 5L

        private const val DEFAULT_TOKEN_TTL_SECONDS = 28_800L
    }
}

/**
 * 打开设备授权链接。
 *
 * 设备授权不依赖自定义 URI Scheme 回跳，所以这里只负责把用户送到浏览器，
 * 授权结果由轮询拿回。缺少浏览器时抛 [ActivityNotFoundException]，由调用方提示用户。
 */
fun openDeviceVerificationPage(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
}
