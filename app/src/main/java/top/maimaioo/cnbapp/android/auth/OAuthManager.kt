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
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString
import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.data.local.OAuthCredentialStore
import top.maimaioo.cnbapp.android.data.local.PendingAuthorizationResult
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

data class OAuthConfig(
    val clientId: String,
    val redirectUri: String,
    val webBaseUrl: String,
)

/**
 * 未注入 client_id 时 BuildConfig 里会保留的占位符。
 * 必须与 app/build.gradle.kts 的 placeholderClientId 保持一致；
 * CI 的 .cnb/verify-apk.sh 也以这个字面量为标志判定「占位符进了包」。
 */
const val PLACEHOLDER_CLIENT_ID = "YOUR_CLIENT_ID"

sealed interface OAuthCallbackResult {
    data object Ignored : OAuthCallbackResult
    data class AuthorizationCode(val code: String, val codeVerifier: String) : OAuthCallbackResult
    data object Cancelled : OAuthCallbackResult
    data class ProviderError(val error: String, val description: String?) : OAuthCallbackResult
    data class Rejected(val reason: Reason) : OAuthCallbackResult

    enum class Reason {
        MALFORMED_URI,
        MALFORMED_QUERY,
        MISSING_STATE,
        DUPLICATE_PARAMETER,
        EXPIRED_STATE,
        STATE_MISMATCH,
        REPLAYED_OR_MISSING_STATE,
        MISSING_CODE,
    }
}

/** Thrown when required public-client configuration is missing (build-time injection). */
class OAuthConfigurationException(message: String) : IllegalStateException(message)

data class TokenResponse(
    val accessToken: String,
    val refreshToken: String?,
    val expiresIn: Long,
    val tokenType: String,
    val scope: String,
)

class OAuthHttpException(val statusCode: Int) : IllegalStateException("OAuth request failed (HTTP $statusCode)")

/**
 * CNB public-client OAuth flow。
 *
 * CNB 官方 OAuth 文档只提供 Authorization Code（`/oauth2/auth` + `/oauth2/token`）流程，
 * 不支持设备授权（RFC 8628，`/oauth2/device/auth`）——该端点会返回 401 invalid_client。
 * 因此这里走 Authorization Code + PKCE，回调通过 Deep Link 回到应用。
 */
class OAuthManager(
    private val credentialStore: OAuthCredentialStore,
    private val config: OAuthConfig = OAuthConfig(
        clientId = BuildConfig.CNB_OAUTH_CLIENT_ID,
        redirectUri = BuildConfig.CNB_OAUTH_REDIRECT_URI,
        webBaseUrl = BuildConfig.CNB_WEB_BASE_URL,
    ),
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build(),
) {

    private val expectedRedirect = parseRedirect(config.redirectUri)
    private val json = Json { ignoreUnknownKeys = true }

    /** Persist a fresh state/verifier pair before handing the user to the browser. */
    fun beginAuthorization(nowMillis: Long = System.currentTimeMillis()): String {
        requireClientId()
        val verifier = generateCodeVerifier()
        val state = generateState()
        credentialStore.savePendingAuthorization(state, verifier, nowMillis)
        return buildAuthorizationUrl(state, generateCodeChallenge(verifier))
    }

    fun openAuthPage(context: Context) {
        val url = beginAuthorization()
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (error: ActivityNotFoundException) {
            credentialStore.clearPendingAuthorization()
            throw error
        } catch (error: SecurityException) {
            credentialStore.clearPendingAuthorization()
            throw error
        }
    }

    fun clearPendingAuthorization() = credentialStore.clearPendingAuthorization()

    fun buildAuthorizationUrl(state: String, challenge: String): String =
        config.webBaseUrl.toHttpUrl().newBuilder()
            .addPathSegments("oauth2/auth")
            .addQueryParameter("response_type", "code")
            .addQueryParameter("client_id", config.clientId)
            .addQueryParameter("redirect_uri", config.redirectUri)
            .addQueryParameter("state", state)
            .addQueryParameter("code_challenge", challenge)
            .addQueryParameter("code_challenge_method", "S256")
            .build()
            .toString()

    /** Validate the redirect origin and atomically consume the matching one-time state. */
    fun validateCallback(
        callbackUrl: String?,
        nowMillis: Long = System.currentTimeMillis(),
    ): OAuthCallbackResult {
        if (callbackUrl.isNullOrBlank()) return OAuthCallbackResult.Ignored
        val actual = try {
            URI(callbackUrl)
        } catch (_: Exception) {
            return OAuthCallbackResult.Rejected(OAuthCallbackResult.Reason.MALFORMED_URI)
        }
        if (!matchesRedirect(actual)) return OAuthCallbackResult.Ignored

        val parameters = try {
            parseQuery(actual.rawQuery)
        } catch (_: IllegalArgumentException) {
            return OAuthCallbackResult.Rejected(OAuthCallbackResult.Reason.MALFORMED_QUERY)
        }
        val states = parameters["state"].orEmpty()
        if (states.isEmpty() || (states.size == 1 && states.single().isBlank())) {
            return OAuthCallbackResult.Rejected(OAuthCallbackResult.Reason.MISSING_STATE)
        }
        if (states.size != 1) {
            return OAuthCallbackResult.Rejected(OAuthCallbackResult.Reason.DUPLICATE_PARAMETER)
        }

        val verifier = when (
            val consumed = credentialStore.consumePendingAuthorization(
                state = states.single(),
                nowMillis = nowMillis,
                maxAgeMillis = AUTHORIZATION_TTL_MILLIS,
            )
        ) {
            is PendingAuthorizationResult.Accepted -> consumed.verifier
            is PendingAuthorizationResult.Rejected -> {
                val reason = when (consumed.reason) {
                    PendingAuthorizationResult.Reason.EXPIRED -> OAuthCallbackResult.Reason.EXPIRED_STATE
                    PendingAuthorizationResult.Reason.STATE_MISMATCH -> OAuthCallbackResult.Reason.STATE_MISMATCH
                    PendingAuthorizationResult.Reason.NO_PENDING_REQUEST,
                    PendingAuthorizationResult.Reason.INVALID_TRANSACTION ->
                        OAuthCallbackResult.Reason.REPLAYED_OR_MISSING_STATE
                }
                return OAuthCallbackResult.Rejected(reason)
            }
        }

        val errors = parameters["error"].orEmpty()
        val descriptions = parameters["error_description"].orEmpty()
        val codes = parameters["code"].orEmpty()
        if (errors.size > 1 || descriptions.size > 1 || codes.size > 1) {
            return OAuthCallbackResult.Rejected(OAuthCallbackResult.Reason.DUPLICATE_PARAMETER)
        }
        if (errors.isNotEmpty()) {
            val error = errors.single()
            if (error.equals("access_denied", ignoreCase = true)) return OAuthCallbackResult.Cancelled
            return OAuthCallbackResult.ProviderError(error, descriptions.singleOrNull())
        }
        val code = codes.singleOrNull()?.takeIf(String::isNotBlank)
            ?: return OAuthCallbackResult.Rejected(OAuthCallbackResult.Reason.MISSING_CODE)
        return OAuthCallbackResult.AuthorizationCode(code, verifier)
    }

    suspend fun exchangeCode(code: String, codeVerifier: String): TokenResponse = withContext(Dispatchers.IO) {
        require(code.isNotBlank()) { "OAuth authorization code is missing" }
        require(codeVerifier.isNotBlank()) { "OAuth code verifier is missing" }
        val body = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("client_id", config.clientId)
            .add("code", code)
            .add("redirect_uri", config.redirectUri)
            .add("code_verifier", codeVerifier)
            .build()
        val request = Request.Builder()
            .url(tokenEndpoint())
            .post(body)
            .build()
        executeTokenRequest(request)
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
                if (it.code == 400 || it.code == 401 || it.code == 403) {
                    credentialStore.clearCredentials()
                }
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

    /** Best-effort revocation. Local credentials are always removed, even if CNB is unavailable. */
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
            val request = Request.Builder()
                .url(revokeEndpoint())
                .post(body)
                .build()
            try {
                client.newCall(request).execute().use { }
            } catch (_: IOException) {
                // Local logout is complete even if server-side revocation is unavailable.
            }
        }
    }

    private fun executeTokenRequest(request: Request): TokenResponse {
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw OAuthHttpException(response.code)
            return parseTokenResponse(response.body?.string().orEmpty(), fallbackRefreshToken = null)
                .also(::saveToken)
        }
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
        )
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

    private fun tokenEndpoint() = "${config.webBaseUrl.trimEnd('/')}/oauth2/token"
    private fun revokeEndpoint() = "${config.webBaseUrl.trimEnd('/')}/oauth2/revoke"

    private fun matchesRedirect(actual: URI): Boolean =
        actual.scheme.equals(expectedRedirect.scheme, ignoreCase = true) &&
            actual.host.equals(expectedRedirect.host, ignoreCase = true) &&
            actual.rawPath == expectedRedirect.rawPath &&
            actual.rawUserInfo == null &&
            actual.port == -1 &&
            actual.rawFragment == null

    private fun parseQuery(rawQuery: String?): Map<String, List<String>> {
        if (rawQuery.isNullOrEmpty()) return emptyMap()
        val result = linkedMapOf<String, MutableList<String>>()
        rawQuery.split('&').filter(String::isNotEmpty).forEach { pair ->
            val separator = pair.indexOf('=')
            val key = decodeQueryPart(if (separator < 0) pair else pair.substring(0, separator))
            val value = if (separator < 0) "" else decodeQueryPart(pair.substring(separator + 1))
            result.getOrPut(key) { mutableListOf() }.add(value)
        }
        return result
    }

    private fun decodeQueryPart(value: String) = URLDecoder.decode(value, StandardCharsets.UTF_8.name())

    companion object {
        const val AUTHORIZATION_TTL_MILLIS = 10 * 60 * 1_000L
        private const val DEFAULT_TOKEN_TTL_SECONDS = 28_800L
        private val secureRandom = SecureRandom()

        fun generateCodeVerifier(): String = randomUrlSafeValue()

        fun generateState(): String = randomUrlSafeValue()

        fun generateCodeChallenge(codeVerifier: String): String {
            require(codeVerifier.length in 43..128) { "Invalid PKCE code_verifier length" }
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(codeVerifier.toByteArray(StandardCharsets.US_ASCII))
            return ByteString.of(*digest).base64Url().trimEnd('=')
        }

        private fun randomUrlSafeValue(): String {
            val bytes = ByteArray(32)
            secureRandom.nextBytes(bytes)
            return ByteString.of(*bytes).base64Url().trimEnd('=')
        }

        private fun parseRedirect(value: String): URI {
            val uri = URI(value)
            require(
                uri.isAbsolute && !uri.scheme.isNullOrBlank() && !uri.host.isNullOrBlank() &&
                    uri.rawPath == "/callback" && uri.rawUserInfo == null && uri.port == -1 &&
                    uri.rawQuery == null && uri.rawFragment == null
            ) { "CNB OAuth redirect URI must contain a scheme, host, and /callback path only" }
            return uri
        }
    }
}
