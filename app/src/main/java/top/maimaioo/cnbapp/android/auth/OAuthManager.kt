package top.maimaioo.cnbapp.android.auth

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.AppIdentity
import top.maimaioo.cnbapp.android.data.local.OAuthCredentialStore
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import top.maimaioo.cnbapp.android.network.DiagnosticInterceptor
import java.io.IOException
import java.util.concurrent.TimeUnit

/** OAuth 设备授权的显式模式。网络失败时不会自动切换。 */
enum class OAuthMode {
    BROKER,
    PUBLIC_CLIENT,
    ;

    companion object {
        fun parse(value: String): OAuthMode = when (value.trim().lowercase()) {
            "broker", "auth_service", "authservice" -> BROKER
            "public", "public_client", "none" -> PUBLIC_CLIENT
            else -> throw OAuthConfigurationException("不支持的 OAuth 模式，请使用 broker 或 public_client")
        }
    }
}

data class OAuthConfig(
    /** 未显式配置时也使用 Broker，避免测试或本地构建误启用 public client。 */
    val mode: OAuthMode = OAuthMode.BROKER,
    val clientId: String = "",
    val webBaseUrl: String = "",
    val authServiceBaseUrl: String = "",
    val appId: String = AppIdentity.cnbAppId,
) {
    companion object {
        fun fromBuildConfig(): OAuthConfig = OAuthConfig(
            mode = OAuthMode.parse(BuildConfig.CNB_OAUTH_MODE),
            clientId = BuildConfig.CNB_OAUTH_CLIENT_ID,
            webBaseUrl = BuildConfig.CNB_WEB_BASE_URL,
            authServiceBaseUrl = BuildConfig.CNB_AUTH_SERVICE_BASE_URL,
        )
    }
}

/** 一次设备授权事务只在内存中存在。 */
class DeviceAuthorization internal constructor(
    val userCode: String,
    val verificationUri: String,
    val verificationUriComplete: String,
    val expiresInSeconds: Long,
    val intervalSeconds: Long,
    internal val transaction: OAuthTransaction,
) {
    /** 仅 public-client 事务存在；Broker 永远返回 null。 */
    internal val deviceCode: String?
        get() = (transaction as? OAuthTransaction.PublicClient)?.deviceCode

    override fun toString(): String = "DeviceAuthorization(redacted)"
}

internal sealed interface OAuthTransaction {
    class Broker internal constructor(
        internal val id: String,
        internal val pollToken: String,
    ) : OAuthTransaction {
        override fun toString(): String = "BrokerTransaction(redacted)"
    }

    class PublicClient internal constructor(
        internal val deviceCode: String,
    ) : OAuthTransaction {
        override fun toString(): String = "PublicClientTransaction(redacted)"
    }
}

/** 错误只保留分类码和 HTTP 状态，不保留响应描述或响应 body。 */
sealed interface DeviceTokenResult {
    data class Authorized(val token: TokenResponse) : DeviceTokenResult
    data class Pending(val retryAfterSeconds: Long? = null) : DeviceTokenResult
    data class SlowDown(val retryAfterSeconds: Long? = null) : DeviceTokenResult
    data object AccessDenied : DeviceTokenResult
    data object Expired : DeviceTokenResult
    data class ConfigurationFailed(val error: String, val statusCode: Int) : DeviceTokenResult
    data class Failed(val error: String, val statusCode: Int) : DeviceTokenResult
}

class OAuthConfigurationException(message: String) : IllegalStateException(message)

data class TokenResponse(
    val accessToken: String,
    val refreshToken: String?,
    val expiresIn: Long,
    val tokenType: String,
    val scope: String,
    val idToken: String? = null,
) {
    override fun toString(): String = "TokenResponse(redacted)"
}

class OAuthHttpException(
    val statusCode: Int,
    val errorCode: String? = null,
    val retryAfterSeconds: Long? = null,
) : IllegalStateException("OAuth request failed (HTTP $statusCode)")

/** OAuth 门面；上层不依赖 AuthService 或 CNB 的具体 endpoint。 */
class OAuthManager(
    private val credentialStore: OAuthCredentialStore,
    private val config: OAuthConfig = OAuthConfig.fromBuildConfig(),
    private val client: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(DiagnosticInterceptor("oauth-http"))
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build(),
    private val installationIdProvider: InstallationIdProvider? = null,
) {

    private val provider: OAuthProvider

    init {
        provider = when (config.mode) {
            OAuthMode.BROKER -> {
                val installation = installationIdProvider
                    ?: throw OAuthConfigurationException("Broker 模式缺少安装实例标识组件")
                BrokerOAuthProvider(config, installation, client)
            }
            OAuthMode.PUBLIC_CLIENT -> PublicClientOAuthProvider(config, client)
        }
    }

    val mode: OAuthMode
        get() = config.mode

    fun requestDeviceAuthorization(): DeviceAuthorization = provider.requestDeviceAuthorization()

    fun pollDeviceToken(authorization: DeviceAuthorization): DeviceTokenResult =
        provider.pollDeviceToken(authorization)

    fun cancelDeviceAuthorization(authorization: DeviceAuthorization) {
        runCatching { provider.cancelDeviceAuthorization(authorization) }
            .onFailure { error ->
                AppDiagnostics.record(
                    "oauth",
                    "取消设备授权失败 ${error::class.java.simpleName}",
                    DiagnosticLevel.WARN,
                )
            }
    }

    fun persistToken(token: TokenResponse) = saveToken(token)

    suspend fun refreshToken(): TokenResponse? = withContext(Dispatchers.IO) {
        refreshTokenBlocking()
    }

    /** API Authenticator 使用；凭据存储上的锁保证并发 401 只刷新一次。 */
    fun refreshTokenBlocking(): TokenResponse? = synchronized(credentialStore) {
        val refresh = credentialStore.refreshToken
        if (refresh.isNullOrBlank()) {
            credentialStore.clearCredentials()
            return@synchronized null
        }

        try {
            provider.refreshToken(refresh).also(::saveToken)
        } catch (error: OAuthHttpException) {
            AppDiagnostics.record(
                "oauth",
                "刷新令牌 HTTP ${error.statusCode}${error.errorCode?.let { " error=$it" }.orEmpty()}",
                DiagnosticLevel.ERROR,
            )
            if (error.statusCode in setOf(400, 401, 403, 404, 410) ||
                error.errorCode == "invalid_grant" || error.errorCode == "invalid_token"
            ) {
                credentialStore.clearCredentials()
            }
            null
        } catch (_: IOException) {
            null
        } catch (_: OAuthConfigurationException) {
            AppDiagnostics.record("oauth", "OAuth 配置被拒绝", DiagnosticLevel.ERROR)
            null
        } catch (_: Exception) {
            credentialStore.clearCredentials()
            null
        }
    }

    /** 先清除本地凭据，再对 access/refresh token 做 best-effort 撤销。 */
    suspend fun revoke() = withContext(Dispatchers.IO) {
        val tokens = synchronized(credentialStore) {
            val value = credentialStore.accessToken to credentialStore.refreshToken
            credentialStore.clear()
            value
        }
        for ((token, hint) in listOf(tokens.first to "access_token", tokens.second to "refresh_token")) {
            if (token.isNullOrBlank()) continue
            try {
                provider.revokeToken(token, hint)
            } catch (error: Exception) {
                AppDiagnostics.record(
                    "oauth",
                    "撤销令牌 HTTP ${error.httpStatusOrNull() ?: "network"}",
                    DiagnosticLevel.WARN,
                )
            }
        }
    }

    private fun saveToken(token: TokenResponse) {
        credentialStore.accessToken = token.accessToken
        credentialStore.refreshToken = token.refreshToken ?: credentialStore.refreshToken
        credentialStore.expiresAtMillis = System.currentTimeMillis() + token.expiresIn * 1_000L
    }

    private fun Exception.httpStatusOrNull(): Int? = (this as? OAuthHttpException)?.statusCode

    companion object {
        const val DEVICE_CODE_GRANT_TYPE = "urn:ietf:params:oauth:grant-type:device_code"
    }
}

/** 统一打开 provider 返回的浏览器地址。 */
fun openDeviceVerificationPage(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
}
