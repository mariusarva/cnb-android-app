package top.maimaioo.cnbapp.android.auth

import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics

/** AuthService Broker provider；CNB client 凭据永远不在本类或 APK 中。 */
internal class BrokerOAuthProvider(
    private val config: OAuthConfig,
    private val installationIdProvider: InstallationIdProvider,
    client: OkHttpClient,
) : OAuthProvider {

    // Poll/revoke 均携带独立凭据，禁止跟随重定向向别的地址泄露凭据。
    private val client = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val baseUrl = config.authServiceBaseUrl.withoutTrailingSlash()

    init {
        check(baseUrl.startsWith("https://")) { "AuthService URL must use HTTPS" }
        check(config.appId.isNotBlank()) { "Broker app ID must not be blank" }
    }

    override fun requestDeviceAuthorization(): DeviceAuthorization {
        val request = serviceRequest("/v1/oauth/cnb/device-authorizations")
            .post("{}".toRequestBody(jsonMediaType))
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw response.oauthException(body)
            val fields = OAuthPayloads.parseObject(body, "Broker authorization response")
            val id = fields.string("id") ?: throw IllegalStateException("Broker response is missing id")
            val pollToken = fields.string("poll_token")
                ?: throw IllegalStateException("Broker response is missing poll_token")
            return OAuthPayloads.deviceAuthorization(
                body = body,
                transaction = OAuthTransaction.Broker(id, pollToken),
                requireDeviceCode = false,
            )
        }
    }

    override fun pollDeviceToken(authorization: DeviceAuthorization): DeviceTokenResult {
        val transaction = authorization.transaction as? OAuthTransaction.Broker
            ?: throw OAuthConfigurationException("Broker provider 收到了 public-client 授权事务")
        val request = serviceRequest("/v1/oauth/cnb/device-authorizations/${transaction.id}/poll")
            .post("{}".toRequestBody(jsonMediaType))
            .header("Authorization", "Bearer ${transaction.pollToken}")
            .build()
        return client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            when {
                response.code == 200 -> {
                    val fields = OAuthPayloads.parseObject(body, "Broker token response")
                    val tokenObject = fields["token"]?.jsonObject
                        ?: throw IllegalStateException("Broker response is missing token")
                    DeviceTokenResult.Authorized(OAuthPayloads.parseTokenObject(tokenObject, accountFields = fields))
                }
                response.code == 202 -> {
                    val interval = response.header("Retry-After")?.toLongOrNull()
                        ?: runCatching {
                            OAuthPayloads.parseObject(body, "Broker pending response")
                                .long("interval")
                        }.getOrNull()
                    DeviceTokenResult.Pending(interval)
                }
                response.code == 403 -> DeviceTokenResult.AccessDenied
                response.code == 404 || response.code == 410 -> DeviceTokenResult.Expired
                response.code == 429 -> DeviceTokenResult.Pending(
                    response.oauthException(body).retryAfterSeconds
                        ?: authorization.intervalSeconds.coerceAtLeast(5L),
                )
                else -> DeviceTokenResult.Failed(OAuthPayloads.errorCode(body), response.code)
            }
        }
    }

    override fun cancelDeviceAuthorization(authorization: DeviceAuthorization) {
        val transaction = authorization.transaction as? OAuthTransaction.Broker ?: return
        val request = serviceRequest("/v1/oauth/cnb/device-authorizations/${transaction.id}")
            .delete()
            .header("Authorization", "Bearer ${transaction.pollToken}")
            .build()
        client.newCall(request).execute().use { response ->
            if (response.code !in 200..299) throw response.oauthException(response.body?.string().orEmpty())
        }
    }

    override fun refreshToken(refreshToken: String): TokenResponse {
        val body = "{\"refresh_token\":${jsonString(refreshToken)}}"
        val request = serviceRequest("/v1/oauth/cnb/tokens/refresh")
            .post(body.toRequestBody(jsonMediaType))
            .build()
        client.newCall(request).execute().use { response ->
            val payload = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw response.oauthException(payload)
            return OAuthPayloads.parseToken(payload, fallbackRefreshToken = refreshToken)
        }
    }

    override fun revokeToken(token: String, tokenTypeHint: String, accountSessionToken: String?) {
        val body = "{\"token\":${jsonString(token)},\"token_type_hint\":${jsonString(tokenTypeHint)}}"
        val builder = serviceRequest("/v1/oauth/cnb/tokens/revoke")
            .post(body.toRequestBody(jsonMediaType))
        accountSessionToken?.takeIf(String::isNotBlank)?.let { builder.header("Authorization", "Bearer $it") }
        val request = builder.build()
        client.newCall(request).execute().use { response ->
            if (response.code !in 200..299) throw response.oauthException(response.body?.string().orEmpty())
            AppDiagnostics.record("oauth", "Broker 撤销令牌 HTTP ${response.code}")
        }
    }

    private fun serviceRequest(path: String): Request.Builder {
        val installationId = installationIdProvider.getOrCreate()
        check(InstallationIdGenerator.isValid(installationId)) {
            "Installation ID must contain 16-128 URL-safe characters"
        }
        return Request.Builder()
            .url(baseUrl + path)
            .header("Accept", "application/json")
            .header("Cache-Control", "no-store")
            .header("X-App-ID", config.appId)
            .header("X-Installation-ID", installationId)
    }

    private fun jsonString(value: String): String = OAuthPayloads.json.encodeToString(value)

    private fun kotlinx.serialization.json.JsonObject.string(name: String): String? =
        get(name)?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)

    private fun kotlinx.serialization.json.JsonObject.long(name: String): Long? =
        get(name)?.jsonPrimitive?.longOrNull?.takeIf { it >= 0L }
}
