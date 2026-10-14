package top.maimaioo.cnbapp.android.auth

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.AppIdentity
import top.maimaioo.cnbapp.android.data.local.OAuthCredentialStore
import top.maimaioo.cnbapp.android.data.local.AccountSessionStore
import top.maimaioo.cnbapp.android.data.local.InMemoryAccountSessionStore
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticResult
import top.maimaioo.cnbapp.android.network.DiagnosticInterceptor
import java.security.MessageDigest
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
    val accountSessionDelivery: AccountSessionDelivery = AccountSessionDelivery.Unsupported,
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
    private val accountSessionStore: AccountSessionStore =
        credentialStore as? AccountSessionStore ?: InMemoryAccountSessionStore(),
    private val clock: () -> Long = System::currentTimeMillis,
) : AccountSessionProvider {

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
                    error = error,
                )
            }
    }

    private val stateLock = credentialStore
    private val refreshLock = Any()
    private val _accountGeneration = MutableStateFlow(0L)
    override val accountGeneration: StateFlow<Long> = _accountGeneration
    override val isLoggedIn: Boolean
        get() = synchronized(stateLock) { !credentialStore.accessToken.isNullOrBlank() }
    private var refreshVersion = 0L
    internal val tokenRefreshVersion: Long
        get() = synchronized(stateLock) { refreshVersion }
    // 两个独立存储不能原子提交；进程重启时也不能让旧账号会话匹配新 CNB 凭据。
    private var accountSession: StoredAccountSession? = runCatching { accountSessionStore.readAccountSession() }.getOrNull()
        ?.takeIf { it.credentialBinding != null && it.credentialBinding == credentialBinding(credentialStore.accessToken) }
    private var accountProblem: AccountSessionException? = null
    private var lastRefreshProblem: AccountSessionException? = null
    private var refreshNotBeforeMillis = 0L
    private var clearingLocalSession = false

    init {
        credentialStore.setCredentialsClearedListener {
            synchronized(stateLock) {
                if (!clearingLocalSession) {
                    _accountGeneration.value += 1L
                    refreshVersion += 1L
                    clearAccountSessionLocked()
                    accountProblem = null
                    lastRefreshProblem = null
                    refreshNotBeforeMillis = 0L
                }
            }
        }
    }

    /** 登录代次在存储锁内更新，过时授权结果不能覆盖退出或新账号。 */
    fun persistToken(token: TokenResponse, expectedGeneration: Long? = null): Boolean = synchronized(stateLock) {
        if (expectedGeneration != null && expectedGeneration != _accountGeneration.value) return@synchronized false
        _accountGeneration.value += 1L
        refreshVersion += 1L
        refreshNotBeforeMillis = 0L
        lastRefreshProblem = null
        clearAccountSessionLocked()
        saveTokenLocked(token, fallbackRefreshToken = null)
        AppDiagnostics.record("oauth", "login_saved=true generation=${_accountGeneration.value}", result = DiagnosticResult.SUCCESS)
        true
    }

    suspend fun refreshToken(): TokenResponse? {
        val context = currentCoroutineContext()
        return withContext(Dispatchers.IO) { refreshTokenBlocking(checkActive = { context.ensureActive() }) }
    }

    /** 锁内重新检查失败的 token 和刷新版本，并发 401 与账号会话恢复共用同一刷新事务。 */
    fun refreshTokenBlocking(expectedAccessToken: String? = null, expectedRefreshVersion: Long? = null): TokenResponse? =
        refreshTokenBlocking(expectedAccessToken, expectedRefreshVersion, checkActive = {})

    private fun refreshTokenBlocking(
        expectedAccessToken: String? = null,
        expectedRefreshVersion: Long? = null,
        checkActive: () -> Unit,
    ): TokenResponse? = try {
        val snapshot = synchronized(stateLock) { refreshSnapshot(expectedAccessToken, expectedRefreshVersion) }
        coordinatedRefresh(snapshot, invalidateSession = false, checkActive = checkActive)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: AccountSessionException) {
        null
    }

    override suspend fun requireAccountSession(forceRefresh: Boolean): StoredAccountSession {
        val context = currentCoroutineContext()
        val snapshot = synchronized(stateLock) {
            if (!isLoggedIn) throw AccountSessionException.SignedOut()
            if (config.mode != OAuthMode.BROKER) throw AccountSessionException.Unsupported()
            if (!forceRefresh) validSessionLocked()?.let { return it }
            if (accountProblem is AccountSessionException.ProfileRequired ||
                (!forceRefresh && accountProblem is AccountSessionException.Unsupported)
            ) {
                throw accountProblem!!
            }
            refreshSnapshot(null)
        }
        return withContext(Dispatchers.IO) {
            coordinatedRefresh(snapshot, invalidateSession = forceRefresh, checkActive = { context.ensureActive() })
            synchronized(stateLock) {
                if (snapshot.generation != _accountGeneration.value || !isLoggedIn) throw AccountSessionException.SignedOut()
                validSessionLocked() ?: throw (accountProblem ?: AccountSessionException.Unavailable())
            }
        }
    }

    private class RefreshSnapshot(
        val generation: Long,
        val version: Long,
        val expectedAccessToken: String?,
    )

    private fun refreshSnapshot(expectedAccessToken: String?, expectedRefreshVersion: Long? = null): RefreshSnapshot = RefreshSnapshot(
        _accountGeneration.value, expectedRefreshVersion ?: refreshVersion, expectedAccessToken,
    )

    private fun coordinatedRefresh(
        snapshot: RefreshSnapshot,
        invalidateSession: Boolean,
        checkActive: () -> Unit,
    ): TokenResponse = synchronized(refreshLock) coordinator@ {
        checkActive()
        val refresh = synchronized(stateLock) {
            if (snapshot.generation != _accountGeneration.value ||
                (credentialStore.accessToken.isNullOrBlank() && credentialStore.refreshToken.isNullOrBlank())
            ) throw AccountSessionException.SignedOut()
            if (snapshot.expectedAccessToken != null && snapshot.expectedAccessToken != credentialStore.accessToken) {
                AppDiagnostics.record("oauth", "refresh_reused=true reason=credential_changed")
                return@coordinator currentTokenLocked()
            }
            if (snapshot.version != refreshVersion) {
                AppDiagnostics.record("oauth", "refresh_reused=true reason=completed_concurrent_request")
                lastRefreshProblem?.let { throw it }
                return@coordinator currentTokenLocked()
            }
            val remaining = retryRemainingLocked()
            if (remaining > 0L) {
                if (lastRefreshProblem is AccountSessionException.RateLimited) throw AccountSessionException.RateLimited(remaining)
                throw AccountSessionException.Unavailable(remaining)
            }
            if (invalidateSession) clearAccountSessionLocked()
            credentialStore.refreshToken?.takeIf(String::isNotBlank)
                ?: throw AccountSessionException.Unsupported()
        }
        // 没有持有存储锁执行网络，退出不会等网络超时。
        try {
            AppDiagnostics.record("oauth", "refresh_started=true generation=${snapshot.generation} account_recovery=$invalidateSession", result = DiagnosticResult.START)
            val response = provider.refreshToken(refresh)
            val saved = synchronized(stateLock) {
                if (snapshot.generation != _accountGeneration.value || credentialStore.refreshToken != refresh) {
                    throw AccountSessionException.SignedOut()
                }
                refreshVersion += 1L
                lastRefreshProblem = null
                refreshNotBeforeMillis = 0L
                saveTokenLocked(response, fallbackRefreshToken = refresh)
                response
            }
            // 响应已经轮换 refresh token；同一账号先保存，再把协程取消交还调用方。
            checkActive()
            AppDiagnostics.record("oauth", "refresh_completed=true generation=${snapshot.generation}", result = DiagnosticResult.SUCCESS)
            saved
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            synchronized(stateLock) {
                if (snapshot.generation != _accountGeneration.value) throw AccountSessionException.SignedOut()
                val failure = mapRefreshFailure(error)
                if (error is OAuthHttpException && error.errorCode in setOf("invalid_grant", "invalid_token")) {
                    clearLocalSessionLocked()
                    throw AccountSessionException.SignedOut()
                }
                refreshVersion += 1L
                lastRefreshProblem = failure
                if (failure is AccountSessionException.ProfileRequired || failure is AccountSessionException.Unsupported) {
                    accountProblem = failure
                }
                val wait = when (failure) {
                    is AccountSessionException.RateLimited -> failure.retryAfterSeconds
                    is AccountSessionException.Unavailable -> failure.retryAfterSeconds ?: 5L
                    else -> 5L
                }
                refreshNotBeforeMillis = expiryMillis(wait)
                AppDiagnostics.record("oauth", "刷新凭据失败 HTTP ${(error as? OAuthHttpException)?.statusCode ?: "network"} retry_after_seconds=$wait", DiagnosticLevel.WARN, error = error)
                throw failure
            }
        }
    }

    /** 同步清除本地身份，再使用不可变快照进行异步撤销；旧撤销永远不触碰新登录。 */
    fun clearLocalSession(): RevocationSnapshot = synchronized(stateLock) { clearLocalSessionLocked() }

    private fun clearLocalSessionLocked(): RevocationSnapshot {
        val snapshot = RevocationSnapshot(
            credentialStore.accessToken, credentialStore.refreshToken, accountSession?.token,
        )
        _accountGeneration.value += 1L
        refreshVersion += 1L
        clearAccountSessionLocked()
        clearingLocalSession = true
        try {
            credentialStore.clear()
        } finally {
            clearingLocalSession = false
        }
        accountProblem = null
        lastRefreshProblem = null
        refreshNotBeforeMillis = 0L
        AppDiagnostics.record("oauth", "local_session_cleared=true generation=${_accountGeneration.value}")
        return snapshot
    }

    suspend fun revoke() {
        val snapshot = clearLocalSession()
        revoke(snapshot)
    }

    suspend fun revoke(snapshot: RevocationSnapshot) = withContext(Dispatchers.IO) {
        for ((token, hint) in listOf(snapshot.accessToken to "access_token", snapshot.refreshToken to "refresh_token")) {
            if (token.isNullOrBlank()) continue
            try {
                currentCoroutineContext().ensureActive()
                provider.revokeToken(token, hint, snapshot.accountSessionToken)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AppDiagnostics.record("oauth", "撤销令牌 HTTP ${(error as? OAuthHttpException)?.statusCode ?: "network"}", DiagnosticLevel.WARN, error = error)
            }
        }
    }

    private fun saveTokenLocked(token: TokenResponse, fallbackRefreshToken: String?) {
        val expiresAt = expiryMillis(token.expiresIn)
        // CNB refresh token 可能已在服务端轮换；必须先提交成功凭据，附加身份失败不可回滚。
        credentialStore.saveCredentials(token.accessToken, token.refreshToken ?: fallbackRefreshToken, expiresAt)
        clearAccountSessionLocked()
        accountProblem = when (val delivery = token.accountSessionDelivery) {
            is AccountSessionDelivery.Available -> {
                try {
                    val session = StoredAccountSession(
                        delivery.token, minOf(expiresAt, expiryMillis(delivery.expiresIn)),
                        credentialBinding(token.accessToken),
                    )
                    accountSessionStore.saveAccountSession(session)
                    accountSession = session
                    null
                } catch (failure: Exception) {
                    AppDiagnostics.record("account", "session_storage_failed=true", DiagnosticLevel.WARN, error = failure)
                    refreshNotBeforeMillis = expiryMillis(5L)
                    AccountSessionException.Unavailable()
                }
            }
            is AccountSessionDelivery.Failed -> {
                refreshNotBeforeMillis = expiryMillis(delivery.retryAfterSeconds ?: 5L)
                when (delivery.error) {
                    AccountSessionDeliveryError.PROFILE_REQUIRED -> AccountSessionException.ProfileRequired()
                    AccountSessionDeliveryError.UNAVAILABLE -> AccountSessionException.Unavailable(delivery.retryAfterSeconds)
                }
            }
            AccountSessionDelivery.Unsupported -> AccountSessionException.Unsupported()
        }
        val deliveryName = when (val delivery = token.accountSessionDelivery) {
            is AccountSessionDelivery.Available -> "available"
            is AccountSessionDelivery.Failed -> "failed_${delivery.error.name}"
            AccountSessionDelivery.Unsupported -> "unsupported"
        }
        AppDiagnostics.record("account", "cnb_credentials_saved=true session_delivery=$deliveryName session_valid=${accountSession != null} refresh_rotated=${token.refreshToken != null && token.refreshToken != fallbackRefreshToken}", result = DiagnosticResult.SUCCESS)
    }

    private fun clearAccountSessionLocked() {
        accountSession = null
        try {
            accountSessionStore.clearAccountSession()
        } catch (failure: Exception) {
            AppDiagnostics.record("oauth", "清除持久账号会话失败", DiagnosticLevel.WARN, error = failure)
        }
    }

    private fun validSessionLocked(): StoredAccountSession? = accountSession
        ?.takeIf {
            val now = clock()
            it.token.isNotBlank() && it.expiresAtMillis > now &&
                it.credentialBinding != null && it.credentialBinding == credentialBinding(credentialStore.accessToken) &&
                (credentialStore.expiresAtMillis <= 0L || credentialStore.expiresAtMillis > now)
        }

    private fun credentialBinding(accessToken: String?): String? = accessToken?.takeIf(String::isNotBlank)?.let { token ->
        MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8))
            .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    private fun currentTokenLocked(): TokenResponse = TokenResponse(
        accessToken = credentialStore.accessToken ?: throw AccountSessionException.SignedOut(),
        refreshToken = credentialStore.refreshToken,
        expiresIn = ((credentialStore.expiresAtMillis - clock()) / 1_000L).coerceAtLeast(0L),
        tokenType = "bearer", scope = "",
    )

    private fun mapRefreshFailure(error: Exception): AccountSessionException = when {
        error is AccountSessionException -> error
        error is OAuthHttpException && error.statusCode == 429 -> AccountSessionException.RateLimited(error.retryAfterSeconds ?: 30L)
        error is OAuthHttpException && error.errorCode == "account_profile_required" -> AccountSessionException.ProfileRequired()
        error is OAuthConfigurationException -> AccountSessionException.Unsupported()
        else -> AccountSessionException.Unavailable((error as? OAuthHttpException)?.retryAfterSeconds)
    }

    private fun retryRemainingLocked(): Long {
        val millis = (refreshNotBeforeMillis - clock()).coerceAtLeast(0L)
        return millis / 1_000L + if (millis % 1_000L > 0L) 1L else 0L
    }

    private fun expiryMillis(seconds: Long): Long {
        val now = clock()
        val duration = if (seconds > Long.MAX_VALUE / 1_000L) Long.MAX_VALUE else seconds.coerceAtLeast(0L) * 1_000L
        return if (duration > Long.MAX_VALUE - now) Long.MAX_VALUE else now + duration
    }

    companion object {
        const val DEVICE_CODE_GRANT_TYPE = "urn:ietf:params:oauth:grant-type:device_code"
    }
}

/** 统一打开 provider 返回的浏览器地址。 */
fun openDeviceVerificationPage(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
}
