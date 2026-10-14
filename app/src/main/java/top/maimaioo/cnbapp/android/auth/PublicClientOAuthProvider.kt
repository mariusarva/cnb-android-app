package top.maimaioo.cnbapp.android.auth

import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

/** CNB public-client provider；只发送公开 client_id，永远不尝试猜测 secret。 */
internal class PublicClientOAuthProvider(
    private val config: OAuthConfig,
    client: OkHttpClient,
) : OAuthProvider {

    private val client = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    private val baseUrl = config.webBaseUrl.withoutTrailingSlash()
    @Volatile
    private var disabledByProvider = false

    init {
        if (config.clientId.isBlank()) {
            throw OAuthConfigurationException(
                "public-client 模式未配置公开 CNB client_id，请显式登记 token_endpoint_auth_method=none 后注入",
            )
        }
        check(baseUrl.startsWith("https://")) { "CNB OAuth URL must use HTTPS" }
    }

    override fun requestDeviceAuthorization(): DeviceAuthorization {
        ensureEnabled()
        val request = Request.Builder()
            .url("$baseUrl/oauth2/device/auth")
            .header("Accept", "application/json")
            .header("Cache-Control", "no-store")
            .post(FormBody.Builder().add("client_id", config.clientId).build())
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val error = response.oauthException(body)
                if (error.errorCode == "invalid_client" || response.code == 401) rejectPublicClient()
                throw error
            }
            val fields = OAuthPayloads.parseObject(body, "device authorization response")
            val deviceCode = fields["device_code"]?.jsonPrimitive?.contentOrNull
                ?.takeIf(String::isNotBlank)
                ?: throw IllegalStateException("OAuth device authorization response is missing device_code")
            return OAuthPayloads.deviceAuthorization(
                body = body,
                transaction = OAuthTransaction.PublicClient(deviceCode),
                requireDeviceCode = true,
            )
        }
    }

    override fun pollDeviceToken(authorization: DeviceAuthorization): DeviceTokenResult {
        ensureEnabled()
        val transaction = authorization.transaction as? OAuthTransaction.PublicClient
            ?: throw OAuthConfigurationException("public-client provider 收到了 Broker 授权事务")
        val request = Request.Builder()
            .url("$baseUrl/oauth2/token")
            .header("Accept", "application/json")
            .header("Cache-Control", "no-store")
            .post(
                FormBody.Builder()
                    .add("grant_type", OAuthManager.DEVICE_CODE_GRANT_TYPE)
                    .add("device_code", transaction.deviceCode)
                    .add("client_id", config.clientId)
                    .build(),
            )
            .build()
        return client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (response.isSuccessful) {
                return DeviceTokenResult.Authorized(OAuthPayloads.parseToken(body))
            }
            val error = response.oauthException(body)
            if (error.errorCode == "invalid_client" || response.code == 401) {
                rejectPublicClient()
                return DeviceTokenResult.ConfigurationFailed("invalid_client", response.code)
            }
            when {
                response.code == 429 -> DeviceTokenResult.Pending(
                    error.retryAfterSeconds ?: authorization.intervalSeconds.coerceAtLeast(5L),
                )
                error.errorCode == "authorization_pending" -> DeviceTokenResult.Pending(error.retryAfterSeconds)
                error.errorCode == "slow_down" -> DeviceTokenResult.SlowDown(error.retryAfterSeconds)
                error.errorCode == "access_denied" -> DeviceTokenResult.AccessDenied
                error.errorCode == "expired_token" || error.errorCode == "invalid_grant" -> DeviceTokenResult.Expired
                else -> DeviceTokenResult.Failed(error.errorCode ?: "unknown", response.code)
            }
        }
    }

    override fun cancelDeviceAuthorization(authorization: DeviceAuthorization) = Unit

    override fun refreshToken(refreshToken: String): TokenResponse {
        ensureEnabled()
        val request = Request.Builder()
            .url("$baseUrl/oauth2/token")
            .header("Accept", "application/json")
            .header("Cache-Control", "no-store")
            .post(
                FormBody.Builder()
                    .add("grant_type", "refresh_token")
                    .add("client_id", config.clientId)
                    .add("refresh_token", refreshToken)
                    .build(),
            )
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val error = response.oauthException(body)
                if (error.errorCode == "invalid_client" || response.code == 401) rejectPublicClient()
                throw error
            }
            return OAuthPayloads.parseToken(body, fallbackRefreshToken = refreshToken)
        }
    }

    override fun revokeToken(token: String, tokenTypeHint: String, accountSessionToken: String?) {
        ensureEnabled()
        val request = Request.Builder()
            .url("$baseUrl/oauth2/revoke")
            .header("Accept", "application/json")
            .header("Cache-Control", "no-store")
            .post(
                FormBody.Builder()
                    .add("client_id", config.clientId)
                    .add("token", token)
                    .add("token_type_hint", tokenTypeHint)
                    .build(),
            )
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val error = response.oauthException(body)
                if (error.errorCode == "invalid_client" || response.code == 401) rejectPublicClient()
                throw error
            }
        }
    }

    private fun ensureEnabled() {
        if (disabledByProvider) {
            throw OAuthConfigurationException(
                "CNB 已拒绝 public client 模式，请确认应用登记为 token_endpoint_auth_method=none",
            )
        }
    }

    private fun rejectPublicClient() {
        disabledByProvider = true
    }
}
