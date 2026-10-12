package top.maimaioo.cnbapp.android.auth

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.JsonNull
import okhttp3.Response
import top.maimaioo.cnbapp.android.utils.parseRetryAfterMillis

internal interface OAuthProvider {
    fun requestDeviceAuthorization(): DeviceAuthorization
    fun pollDeviceToken(authorization: DeviceAuthorization): DeviceTokenResult
    fun cancelDeviceAuthorization(authorization: DeviceAuthorization)
    fun refreshToken(refreshToken: String): TokenResponse
    fun revokeToken(token: String, tokenTypeHint: String, accountSessionToken: String? = null)
}

internal object OAuthPayloads {
    val json = Json { ignoreUnknownKeys = true }

    fun errorCode(body: String): String = runCatching {
        json.parseToJsonElement(body).jsonObject["error"]?.jsonPrimitive?.contentOrNull
    }.getOrNull()?.takeIf(String::isNotBlank) ?: "unknown"

    fun retryAfterSeconds(response: Response): Long? = parseRetryAfterMillis(response.header("Retry-After"))
        ?.let { it / 1_000L + if (it % 1_000L > 0) 1L else 0L }

    fun parseToken(body: String, fallbackRefreshToken: String? = null): TokenResponse =
        parseTokenObject(parseObject(body, "OAuth token response"), fallbackRefreshToken)

    fun parseTokenObject(
        fields: JsonObject,
        fallbackRefreshToken: String? = null,
        accountFields: JsonObject = fields,
    ): TokenResponse {
        fun string(name: String): String? = fields[name]?.jsonPrimitive?.contentOrNull
        val accessToken = string("access_token")?.takeIf(String::isNotBlank)
            ?: throw IllegalStateException("OAuth token response did not contain an access token")
        val expiresIn = fields["expires_in"]?.jsonPrimitive?.longOrNull ?: DEFAULT_TOKEN_TTL_SECONDS
        if (expiresIn <= 0L) throw IllegalStateException("OAuth token response contained an invalid expiry")
        return TokenResponse(
            accessToken = accessToken,
            refreshToken = string("refresh_token")?.takeIf(String::isNotBlank) ?: fallbackRefreshToken,
            expiresIn = expiresIn,
            tokenType = string("token_type")?.ifBlank { "bearer" } ?: "bearer",
            scope = string("scope").orEmpty(),
            idToken = string("id_token")?.takeIf(String::isNotBlank),
            accountSessionDelivery = parseAccountSession(accountFields),
        )
    }

    /** 附加会话损坏不能丢弃已经取得、可能已轮换的 CNB 凭据。 */
    private fun parseAccountSession(fields: JsonObject): AccountSessionDelivery = runCatching {
        if (!fields.containsKey("account_session") && !fields.containsKey("account_session_error")) {
            return@runCatching AccountSessionDelivery.Unsupported
        }
        val value = fields["account_session"]
        if (value != null && value != JsonNull) {
            val session = value.jsonObject
            val token = session["token"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
            val ttl = session["expires_in"]?.jsonPrimitive?.longOrNull
            val type = session["token_type"]?.jsonPrimitive?.contentOrNull
            if (token != null && ttl != null && ttl > 0L && type.equals("bearer", ignoreCase = true)) {
                return@runCatching AccountSessionDelivery.Available(token, ttl)
            }
            return@runCatching AccountSessionDelivery.Failed(AccountSessionDeliveryError.UNAVAILABLE)
        }
        val error = fields["account_session_error"]?.takeIf { it != JsonNull }?.jsonObject
        val code = error?.get("error")?.jsonPrimitive?.contentOrNull
        val retry = error?.get("retry_after")?.jsonPrimitive?.longOrNull?.takeIf { it >= 0L }
        AccountSessionDelivery.Failed(
            if (code == "account_profile_required") AccountSessionDeliveryError.PROFILE_REQUIRED
            else AccountSessionDeliveryError.UNAVAILABLE,
            retry,
        )
    }.getOrElse { AccountSessionDelivery.Failed(AccountSessionDeliveryError.UNAVAILABLE) }

    fun parseObject(body: String, description: String): JsonObject = runCatching {
        json.parseToJsonElement(body).jsonObject
    }.getOrElse { throw IllegalStateException("Invalid $description") }

    fun deviceAuthorization(
        body: String,
        transaction: OAuthTransaction,
        requireDeviceCode: Boolean,
    ): DeviceAuthorization {
        val fields = parseObject(body, "device authorization response")
        fun string(name: String): String? = fields[name]?.jsonPrimitive?.contentOrNull
        val deviceCode = string("device_code")?.takeIf(String::isNotBlank)
        if (requireDeviceCode && deviceCode == null) {
            throw IllegalStateException("OAuth device authorization response is missing device_code")
        }
        val userCode = string("user_code")?.takeIf(String::isNotBlank)
            ?: throw IllegalStateException("OAuth device authorization response is missing user_code")
        val verificationUri = string("verification_uri")?.takeIf(String::isNotBlank)
            ?: throw IllegalStateException("OAuth device authorization response is missing verification_uri")
        check(verificationUri.startsWith("https://")) { "OAuth verification URI must use HTTPS" }
        val verificationUriComplete = string("verification_uri_complete")?.takeIf(String::isNotBlank)
            ?: "$verificationUri?user_code=$userCode"
        check(verificationUriComplete.startsWith("https://")) {
            "OAuth verification URI complete must use HTTPS"
        }
        val expiresIn = fields["expires_in"]?.jsonPrimitive?.longOrNull
            ?.takeIf { it > 0L } ?: DEFAULT_DEVICE_CODE_TTL_SECONDS
        val interval = fields["interval"]?.jsonPrimitive?.longOrNull
            ?.takeIf { it > 0L } ?: DEFAULT_POLL_INTERVAL_SECONDS
        return DeviceAuthorization(
            userCode = userCode,
            verificationUri = verificationUri,
            verificationUriComplete = verificationUriComplete,
            expiresInSeconds = expiresIn,
            intervalSeconds = interval,
            transaction = if (requireDeviceCode) {
                OAuthTransaction.PublicClient(deviceCode!!)
            } else transaction,
        )
    }

    private const val DEFAULT_DEVICE_CODE_TTL_SECONDS = 600L
    private const val DEFAULT_POLL_INTERVAL_SECONDS = 5L
    private const val DEFAULT_TOKEN_TTL_SECONDS = 28_800L
}

internal fun String.withoutTrailingSlash(): String = trimEnd('/')

internal fun Response.oauthException(body: String): OAuthHttpException = OAuthHttpException(
    statusCode = code,
    errorCode = OAuthPayloads.errorCode(body),
    retryAfterSeconds = OAuthPayloads.retryAfterSeconds(this),
)
