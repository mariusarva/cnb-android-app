package top.maimaioo.cnbapp.android.auth

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
import java.io.IOException
import java.net.URI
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
private const val PLACEHOLDER_CLIENT_ID = "YOUR_CLIENT_ID"

/** Values safe to show while device authorization is pending. */
class DeviceAuthorization internal constructor(
    val userCode: String,
    val verificationUri: String,
    val verificationUriComplete: String,
    val expiresAtMillis: Long,
    val intervalSeconds: Long,
    internal val deviceCode: String,
)

sealed interface DeviceAuthorizationStatus {
    data object Pending : DeviceAuthorizationStatus
    data object SlowDown : DeviceAuthorizationStatus
}

class OAuthDeviceAuthorizationException(
    val errorCode: String,
    val description: String? = null,
) : IOException("CNB OAuth device authorization failed: $errorCode")

/** Thrown when required public-client configuration is missing (build-time injection). */
class OAuthConfigurationException(message: String) : IllegalStateException(message)

data class TokenResponse(
    val accessToken: String,
    val refreshToken: String?,
    val expiresIn: Long,
    val tokenType: String,
    val scope: String,
)

/** CNB public-client OAuth flow using RFC 8628 Device Authorization Grant. */
class OAuthManager(
    private val credentialStore: OAuthCredentialStore,
    private val config: OAuthConfig = OAuthConfig(
        clientId = BuildConfig.CNB_OAUTH_CLIENT_ID,
        webBaseUrl = BuildConfig.CNB_WEB_BASE_URL,
    ),
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build(),
) {

    private val json = Json { ignoreUnknownKeys = true }

    /** Request a device code. The device code remains only in this in-memory session. */
    suspend fun requestDeviceAuthorization(
        nowMillis: Long = System.currentTimeMillis(),
    ): DeviceAuthorization = withContext(Dispatchers.IO) {
        requireClientId()
        val body = FormBody.Builder()
            .add("client_id", config.clientId)
            .build()
        val request = Request.Builder()
            .url(deviceAuthorizationEndpoint())
            .post(body)
            .build()

        client.newCall(request).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw parseOAuthError(responseBody, response.code)
            parseDeviceAuthorization(responseBody, nowMillis)
        }
    }

    /** Open only the HTTPS verification URL returned by CNB. */
    fun openVerificationPage(context: Context, authorization: DeviceAuthorization) {
        val uri = parseVerificationUri(authorization.verificationUriComplete)
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri.toString()))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /** Poll until CNB returns tokens or the short-lived device authorization expires. */
    suspend fun pollForToken(
        authorization: DeviceAuthorization,
        nowMillis: () -> Long = System::currentTimeMillis,
        sleep: suspend (Long) -> Unit = { delay(it) },
        onStatus: (DeviceAuthorizationStatus) -> Unit = {},
    ): TokenResponse = withContext(Dispatchers.IO) {
        var intervalSeconds = authorization.intervalSeconds.coerceAtLeast(1L)
        while (true) {
            val remaining = authorization.expiresAtMillis - nowMillis()
            if (remaining <= 0L) throw OAuthDeviceAuthorizationException(ERROR_EXPIRED_TOKEN)
            sleep(minOf(intervalSeconds * 1_000L, remaining))
            if (nowMillis() >= authorization.expiresAtMillis) {
                throw OAuthDeviceAuthorizationException(ERROR_EXPIRED_TOKEN)
            }

            val result = requestDeviceToken(authorization.deviceCode)
            if (result.token != null) {
                saveToken(result.token)
                return@withContext result.token
            }

            val error = result.error ?: OAuthDeviceAuthorizationException("invalid_response")
            when (error.errorCode) {
                ERROR_AUTHORIZATION_PENDING -> onStatus(DeviceAuthorizationStatus.Pending)
                ERROR_SLOW_DOWN -> {
                    intervalSeconds += 5L
                    onStatus(DeviceAuthorizationStatus.SlowDown)
                }
                else -> throw error
            }
        }
        @Suppress("UNREACHABLE_CODE")
        error("Unreachable: poll loop must return a token or throw")
    }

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
                if (it.code == 400 || it.code == 401 || it.code == 403) credentialStore.clearCredentials()
                return@synchronized null
            }
            try {
                parseTokenResponse(it.body?.string().orEmpty(), fallbackRefreshToken = refresh)
                    .also(::saveToken)
            } catch (_: Exception) {
                credentialStore.clearCredentials()
                null
            }
        }
    }

    /** Best-effort revocation. Local credentials are always removed. */
    suspend fun revoke() = withContext(Dispatchers.IO) {
        val tokens = synchronized(credentialStore) {
            listOf(
                credentialStore.accessToken to "access_token",
                credentialStore.refreshToken to "refresh_token",
            ).also { credentialStore.clear() }
        }
        for ((token, hint) in tokens) {
            if (token.isNullOrBlank()) continue
            val body = FormBody.Builder()
                .add("client_id", config.clientId)
                .add("token", token)
                .add("token_type_hint", hint)
                .build()
            try {
                client.newCall(Request.Builder().url(revokeEndpoint()).post(body).build()).execute().use { }
            } catch (_: IOException) {
                // Local logout is complete even if server-side revocation is unavailable.
            }
        }
    }

    private fun requestDeviceToken(deviceCode: String): DeviceTokenResult {
        val body = FormBody.Builder()
            .add("grant_type", DEVICE_CODE_GRANT_TYPE)
            .add("device_code", deviceCode)
            .add("client_id", config.clientId)
            .build()
        val request = Request.Builder().url(tokenEndpoint()).post(body).build()
        client.newCall(request).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (response.isSuccessful) return DeviceTokenResult(token = parseTokenResponse(responseBody, null))
            return DeviceTokenResult(error = parseOAuthError(responseBody, response.code))
        }
    }

    private fun parseDeviceAuthorization(body: String, nowMillis: Long): DeviceAuthorization {
        val fields = parseObject(body, "CNB returned an invalid device authorization response")
        fun string(name: String): String? = fields[name]?.jsonPrimitive?.contentOrNull
        val deviceCode = string("device_code")?.takeIf(String::isNotBlank)
            ?: throw IllegalStateException("CNB device authorization response did not contain a device code")
        val userCode = string("user_code")?.takeIf(String::isNotBlank)
            ?: throw IllegalStateException("CNB device authorization response did not contain a user code")
        val verificationUri = string("verification_uri")?.takeIf(String::isNotBlank)
            ?: throw IllegalStateException("CNB device authorization response did not contain a verification URI")
        val verificationUriComplete = string("verification_uri_complete")?.takeIf(String::isNotBlank)
            ?: throw IllegalStateException("CNB device authorization response did not contain a complete verification URI")
        val expiresIn = fields["expires_in"]?.jsonPrimitive?.longOrNull
            ?: throw IllegalStateException("CNB device authorization response did not contain an expiry")
        if (expiresIn <= 0L) throw IllegalStateException("CNB device authorization response contained an invalid expiry")
        val interval = fields["interval"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }
            ?: DEFAULT_POLL_INTERVAL_SECONDS

        val baseUri = parseVerificationUri(verificationUri)
        val completeUri = parseVerificationUri(verificationUriComplete)
        require(baseUri.host.equals(completeUri.host, ignoreCase = true)) {
            "CNB device authorization URLs must use the same host"
        }
        return DeviceAuthorization(
            userCode = userCode,
            verificationUri = verificationUri,
            verificationUriComplete = verificationUriComplete,
            expiresAtMillis = nowMillis + expiresIn * 1_000L,
            intervalSeconds = interval,
            deviceCode = deviceCode,
        )
    }

    private fun parseTokenResponse(body: String, fallbackRefreshToken: String?): TokenResponse {
        val fields = parseObject(body, "CNB returned an invalid OAuth token response")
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
        )
    }

    private fun parseOAuthError(body: String, statusCode: Int): OAuthDeviceAuthorizationException {
        val fields = runCatching { parseObject(body, "") }.getOrNull()
        val error = fields?.get("error")?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
            ?: "http_$statusCode"
        return OAuthDeviceAuthorizationException(
            errorCode = error,
            description = fields?.get("error_description")?.jsonPrimitive?.contentOrNull,
        )
    }

    private fun parseObject(body: String, message: String) = try {
        json.parseToJsonElement(body).jsonObject
    } catch (_: Exception) {
        throw IllegalStateException(message.ifBlank { "CNB returned an invalid OAuth response" })
    }

    private fun saveToken(token: TokenResponse) {
        credentialStore.accessToken = token.accessToken
        credentialStore.refreshToken = token.refreshToken
        credentialStore.expiresAtMillis = System.currentTimeMillis() + token.expiresIn * 1_000L
    }

    private fun requireClientId() {
        if (config.clientId.isBlank() || config.clientId == PLACEHOLDER_CLIENT_ID) {
            throw OAuthConfigurationException(
                "CNB OAuth client_id 未配置，请通过 CNB_OAUTH_CLIENT_ID 注入后重新打包",
            )
        }
    }

    private fun deviceAuthorizationEndpoint() = "${config.webBaseUrl.trimEnd('/')}/oauth2/device/auth"
    private fun tokenEndpoint() = "${config.webBaseUrl.trimEnd('/')}/oauth2/token"
    private fun revokeEndpoint() = "${config.webBaseUrl.trimEnd('/')}/oauth2/revoke"

    private fun parseVerificationUri(value: String): URI {
        val uri = URI(value)
        require(uri.isAbsolute && uri.scheme.equals("https", ignoreCase = true)) {
            "CNB verification URI must use HTTPS"
        }
        require(!uri.host.isNullOrBlank() && uri.rawUserInfo == null && uri.rawFragment == null) {
            "CNB verification URI is malformed"
        }
        return uri
    }

    private data class DeviceTokenResult(
        val token: TokenResponse? = null,
        val error: OAuthDeviceAuthorizationException? = null,
    )

    companion object {
        const val DEVICE_CODE_GRANT_TYPE = "urn:ietf:params:oauth:grant-type:device_code"
        const val ERROR_AUTHORIZATION_PENDING = "authorization_pending"
        const val ERROR_SLOW_DOWN = "slow_down"
        const val ERROR_ACCESS_DENIED = "access_denied"
        const val ERROR_EXPIRED_TOKEN = "expired_token"
        const val DEFAULT_POLL_INTERVAL_SECONDS = 5L
        private const val DEFAULT_TOKEN_TTL_SECONDS = 28_800L
    }
}
