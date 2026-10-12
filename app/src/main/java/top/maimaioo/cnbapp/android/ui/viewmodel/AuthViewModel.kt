package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.serialization.SerializationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.auth.DeviceAuthorization
import top.maimaioo.cnbapp.android.auth.DeviceTokenResult
import top.maimaioo.cnbapp.android.auth.OAuthConfigurationException
import top.maimaioo.cnbapp.android.auth.OAuthHttpException
import top.maimaioo.cnbapp.android.auth.OAuthManager
import top.maimaioo.cnbapp.android.auth.openDeviceVerificationPage
import top.maimaioo.cnbapp.android.data.model.User
import top.maimaioo.cnbapp.android.data.local.UserProfileCache
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import retrofit2.HttpException
import java.io.IOException

/** CNB 设备授权登录的界面状态。 */
data class DeviceAuthorizationUiState(
    val userCode: String,
    val verificationUriComplete: String,
)

/** Authentication state for the explicitly selected CNB OAuth provider. */
class AuthViewModel(app: Application) : AndroidViewModel(app) {

    private val cnbApp = app as CNBApplication
    private val oauthManager: OAuthManager = cnbApp.oauthManager
    private val repository: CNBApiRepository = cnbApp.apiRepository
    private val profileCache = UserProfileCache(cnbApp.tokenStore)

    private val _isLoggedIn = MutableStateFlow(cnbApp.tokenStore.isLoggedIn)
    val isLoggedIn: StateFlow<Boolean> = _isLoggedIn
    /** 登录、退出会递增；普通令牌刷新保留同一账号代次。 */
    val accountGeneration: StateFlow<Long> = oauthManager.accountGeneration

    private val _currentUser = MutableStateFlow(profileCache.cachedUser())
    val currentUser: StateFlow<User?> = _currentUser

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _isAuthorizing = MutableStateFlow(false)
    val isAuthorizing: StateFlow<Boolean> = _isAuthorizing

    /** 非空时表示正在等待用户在浏览器完成授权，界面展示 user_code 与授权链接。 */
    private val _deviceAuthorization = MutableStateFlow<DeviceAuthorizationUiState?>(null)
    val deviceAuthorization: StateFlow<DeviceAuthorizationUiState?> = _deviceAuthorization

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private var pollingJob: Job? = null
    private var authorizationJob: Job? = null
    private var pendingAuthorization: DeviceAuthorization? = null
    private var profileJob: Job? = null
    private var profileRequestVersion = 0L
    private var authorizationVersion = 0L

    init {
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            cnbApp.tokenStore.sessionInvalidated.collect {
                // 旧会话的通知可能在重新登录后才到达，不能清掉新账号。
                handleSessionInvalidation()
            }
        }
        handleSessionInvalidation()
        if (_isLoggedIn.value) loadCurrentUser()
    }

    private fun handleSessionInvalidation() {
        if (!_isLoggedIn.value || cnbApp.tokenStore.isLoggedIn) return
        cnbApp.stopNpcPreloading()
        cnbApp.updateRepository.resetAccount()
        repository.clearSessionCache()
        clearProfile()
        _isLoggedIn.value = false
        _error.value = "登录状态已失效，请重新授权登录。"
    }

    fun loadCurrentUser() {
        if (!_isLoggedIn.value || _loading.value) return
        val requestVersion = ++profileRequestVersion
        _loading.value = true
        _error.value = null
        profileJob = viewModelScope.launch {
            try {
                val currentUser = profileCache.refresh { repository.getCurrentUser() } ?: return@launch
                if (requestVersion != profileRequestVersion || !_isLoggedIn.value) return@launch
                _currentUser.value = currentUser
                AppDiagnostics.record(
                    "profile",
                    "用户 ${currentUser.username} avatar=${imageReferenceSummary(currentUser.avatar)}",
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (requestVersion != profileRequestVersion) return@launch
                if (!cnbApp.tokenStore.isLoggedIn) {
                    handleSessionInvalidation()
                } else {
                    _error.value = when (error) {
                        is HttpException -> AuthErrorMessages.currentUserHttpError(
                            statusCode = error.code(),
                            requestId = error.response()?.headers()?.get("X-Request-ID")
                                ?: error.response()?.headers()?.get("X-Trace-ID"),
                        )
                        is IOException -> "无法连接 CNB 用户接口，请检查网络后重试。"
                        is SerializationException -> "CNB 用户接口返回的数据无法识别，请稍后重试。"
                        else -> "加载 CNB 用户资料失败，请稍后重试。"
                    }
                }
            } finally {
                if (requestVersion == profileRequestVersion) _loading.value = false
            }
        }
    }

    private fun clearProfile() {
        profileRequestVersion += 1
        profileJob?.cancel()
        profileJob = null
        profileCache.clear()
        _currentUser.value = null
        _loading.value = false
    }

    /**
     * 发起设备授权登录：申请授权会话并展示授权入口，同时按服务端 interval 轮询令牌。
     */
    fun loginWithCNB() {
        if (_isAuthorizing.value || _loading.value) return
        val attempt = ++authorizationVersion
        val account = accountGeneration.value
        _error.value = null
        _isAuthorizing.value = true
        authorizationJob = viewModelScope.launch {
            val authorization = try {
                // requestDeviceAuthorization 使用 OkHttp 同步请求，不能在主线程执行。
                withContextIo { oauthManager.requestDeviceAuthorization() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (configurationError: OAuthConfigurationException) {
                AppDiagnostics.record(
                    "oauth-ui",
                    "设备授权配置被拒绝: ${configurationError::class.java.simpleName}",
                    DiagnosticLevel.ERROR,
                )
                _isAuthorizing.value = false
                _error.value = configurationError.message
                    ?: "应用未配置 CNB client_id，请使用注入 client_id 的构建重新安装。"
                return@launch
            } catch (httpError: OAuthHttpException) {
                _isAuthorizing.value = false
                _error.value = if (httpError.errorCode == "invalid_client" || httpError.statusCode == 401) {
                    "CNB public client 配置被拒绝，请确认应用已登记为 none。"
                } else {
                    "无法发起 OAuth 授权，请检查网络后重试。"
                }
                return@launch
            } catch (error: Exception) {
                AppDiagnostics.record(
                    "oauth-ui",
                    "设备授权申请异常: ${error::class.java.simpleName}",
                    DiagnosticLevel.ERROR,
                )
                _isAuthorizing.value = false
                _error.value = "无法发起 CNB 设备授权，请检查网络后重试。"
                return@launch
            }

            if (!_isAuthorizing.value || attempt != authorizationVersion || account != accountGeneration.value) {
                withContextIo { oauthManager.cancelDeviceAuthorization(authorization) }
                return@launch
            }

            _deviceAuthorization.value = DeviceAuthorizationUiState(
                userCode = authorization.userCode,
                verificationUriComplete = authorization.verificationUriComplete,
            )
            pendingAuthorization = authorization
            authorizationJob = null

            startPolling(authorization, attempt, account)
        }
    }

    /** 重新打开授权页（用户误关浏览器/换设备继续授权时用）。 */
    fun reopenVerificationPage() {
        val state = _deviceAuthorization.value ?: return
        try {
            openDeviceVerificationPage(getApplication(), state.verificationUriComplete)
        } catch (_: ActivityNotFoundException) {
            _error.value = "无法打开浏览器，请手动访问授权链接。"
        }
    }

    private fun startPolling(authorization: DeviceAuthorization, attempt: Long, account: Long) {
        pollingJob?.cancel()
        pollingJob = viewModelScope.launch {
            val intervalMillis = authorization.intervalSeconds.coerceAtLeast(1L) * 1_000L
            var waitMillis = intervalMillis
            val deadline = System.currentTimeMillis() + authorization.expiresInSeconds * 1_000L

            while (System.currentTimeMillis() < deadline && attempt == authorizationVersion && account == accountGeneration.value) {
                delay(waitMillis)
                val result = try {
                    withContextIo { oauthManager.pollDeviceToken(authorization) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: IOException) {
                    // 短暂断网只延迟下一轮，整体轮询仍受 expires_in 限制。
                    waitMillis = (waitMillis * 2L).coerceAtMost(MAX_POLL_INTERVAL_MILLIS)
                    DeviceTokenResult.Pending()
                } catch (configurationError: OAuthConfigurationException) {
                    finishWithError(configurationError.message ?: "OAuth 配置不可用，请重新安装正确配置的版本。")
                    return@launch
                } catch (httpError: OAuthHttpException) {
                    finishWithError(
                        if (httpError.statusCode == 401) {
                            "OAuth 授权会话已失效，请重新发起登录。"
                        } else {
                            "OAuth 授权请求失败，请稍后重试。"
                        },
                    )
                    return@launch
                } catch (error: Exception) {
                    AppDiagnostics.record(
                        "oauth-ui",
                        "设备授权轮询异常: ${error::class.java.simpleName}",
                        DiagnosticLevel.ERROR,
                    )
                    finishWithError("CNB 授权登录失败，请稍后重试。")
                    return@launch
                }
                if (attempt != authorizationVersion || account != accountGeneration.value) return@launch
                when (result) {
                    is DeviceTokenResult.Authorized -> {
                        if (!oauthManager.persistToken(result.token, expectedGeneration = account)) return@launch
                        clearProfile()
                        cnbApp.stopNpcPreloading()
                        repository.clearSessionCache()
                        cnbApp.updateRepository.resetAccount()
                        pendingAuthorization = null
                        _deviceAuthorization.value = null
                        _isAuthorizing.value = false
                        _isLoggedIn.value = true
                        loadCurrentUser()
                        return@launch
                    }
                    is DeviceTokenResult.Pending -> {
                        waitMillis = result.retryAfterSeconds?.coerceAtLeast(1L)?.times(1_000L) ?: waitMillis
                    }
                    is DeviceTokenResult.SlowDown -> {
                        waitMillis = result.retryAfterSeconds?.coerceAtLeast(1L)?.times(1_000L)
                            ?: (waitMillis + 5_000L)
                    }
                    DeviceTokenResult.AccessDenied -> {
                        finishWithError("已取消 CNB 授权。")
                        return@launch
                    }
                    DeviceTokenResult.Expired -> {
                        finishWithError("授权码已过期，请重新发起登录。")
                        return@launch
                    }
                    is DeviceTokenResult.ConfigurationFailed -> {
                        finishWithError("CNB public client 配置被拒绝，请确认应用已登记为 none。")
                        return@launch
                    }
                    is DeviceTokenResult.Failed -> {
                        finishWithError("CNB 授权登录失败，请稍后重试（HTTP ${result.statusCode}）。")
                        return@launch
                    }
                }
            }
            finishWithError("授权码已过期，请重新发起登录。")
        }
    }

    fun cancelAuthorization() {
        authorizationVersion += 1
        val authorization = pendingAuthorization
        authorizationJob?.cancel()
        authorizationJob = null
        pollingJob?.cancel()
        pollingJob = null
        pendingAuthorization = null
        _deviceAuthorization.value = null
        _isAuthorizing.value = false
        if (authorization != null) {
            viewModelScope.launch(Dispatchers.IO) {
                oauthManager.cancelDeviceAuthorization(authorization)
            }
        }
    }

    private fun finishWithError(message: String) {
        val authorization = pendingAuthorization
        pollingJob = null
        pendingAuthorization = null
        _deviceAuthorization.value = null
        _isAuthorizing.value = false
        _error.value = message
        if (authorization != null) {
            viewModelScope.launch(Dispatchers.IO) {
                oauthManager.cancelDeviceAuthorization(authorization)
            }
        }
    }

    fun logout() {
        cancelAuthorization()
        // 同步清除本地身份，后台 revoke 只持有旧快照，不会清除随后登录的新账号。
        val revocation = oauthManager.clearLocalSession()
        cnbApp.stopNpcPreloading()
        cnbApp.updateRepository.resetAccount()
        repository.clearSessionCache()
        clearProfile()
        _isLoggedIn.value = false
        _error.value = null
        viewModelScope.launch {
            oauthManager.revoke(revocation)
        }
    }

    fun clearError() {
        _error.value = null
    }

    override fun onCleared() {
        authorizationJob?.cancel()
        pollingJob?.cancel()
        profileJob?.cancel()
        super.onCleared()
    }

    private suspend fun <T> withContextIo(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private companion object {
        private const val MAX_POLL_INTERVAL_MILLIS = 60_000L
    }
}

/** 诊断头像来源时只保留地址位置，避免把签名参数或其他敏感信息写入日志。 */
private fun imageReferenceSummary(value: String?): String {
    val uri = value?.trim()?.takeIf(String::isNotBlank)?.let(Uri::parse) ?: return "none"
    return if (uri.host != null) {
        "${uri.scheme ?: "relative"}://${uri.host}${uri.encodedPath.orEmpty()}"
    } else {
        uri.encodedPath ?: "relative"
    }
}

class AuthViewModelFactory(
    private val app: CNBApplication,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
        AuthViewModel(app) as T
}
