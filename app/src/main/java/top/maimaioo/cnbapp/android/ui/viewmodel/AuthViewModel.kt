package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.auth.DeviceAuthorization
import top.maimaioo.cnbapp.android.auth.DeviceTokenResult
import top.maimaioo.cnbapp.android.auth.OAuthConfigurationException
import top.maimaioo.cnbapp.android.auth.OAuthHttpException
import top.maimaioo.cnbapp.android.auth.OAuthManager
import top.maimaioo.cnbapp.android.auth.openDeviceVerificationPage
import top.maimaioo.cnbapp.android.data.model.User
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import top.maimaioo.cnbapp.android.repository.AlphaEligibilityState
import top.maimaioo.cnbapp.android.repository.ChannelNotAllowedException
import top.maimaioo.cnbapp.android.repository.InvalidInvitationException
import top.maimaioo.cnbapp.android.repository.RateLimitedException
import top.maimaioo.cnbapp.android.repository.UpdateRepository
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
    private val updateRepository: UpdateRepository = cnbApp.updateRepository

    private val _isLoggedIn = MutableStateFlow(cnbApp.tokenStore.isLoggedIn)
    val isLoggedIn: StateFlow<Boolean> = _isLoggedIn

    private val _currentUser = MutableStateFlow<User?>(null)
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

    private val _alphaEligibility = MutableStateFlow<AlphaEligibilityState>(
        if (BuildConfig.CNB_UPDATE_CHANNEL == "alpha") {
            AlphaEligibilityState.NotChecked
        } else {
            AlphaEligibilityState.NotRequired
        },
    )
    val alphaEligibility: StateFlow<AlphaEligibilityState> = _alphaEligibility

    private val _alphaAccessBusy = MutableStateFlow(false)
    val alphaAccessBusy: StateFlow<Boolean> = _alphaAccessBusy

    private val _alphaAccessError = MutableStateFlow<String?>(null)
    val alphaAccessError: StateFlow<String?> = _alphaAccessError

    private var pollingJob: Job? = null
    private var authorizationJob: Job? = null
    private var pendingAuthorization: DeviceAuthorization? = null

    init {
        if (BuildConfig.CNB_UPDATE_CHANNEL == "alpha") {
            viewModelScope.launch {
                updateRepository.alphaEligibility.collect { _alphaEligibility.value = it }
            }
            viewModelScope.launch(Dispatchers.IO) {
                updateRepository.verifyAlphaEligibility()
            }
        }
        if (_isLoggedIn.value) loadCurrentUser()
        viewModelScope.launch {
            cnbApp.tokenStore.sessionInvalidated.collect {
                _isLoggedIn.value = false
                _currentUser.value = null
                _error.value = "登录状态已失效，请重新授权登录。"
            }
        }
    }

    fun submitAlphaInvitation(invitationCode: String) {
        if (BuildConfig.CNB_UPDATE_CHANNEL != "alpha" || _alphaAccessBusy.value) return
        _alphaAccessError.value = null
        _alphaAccessBusy.value = true
        viewModelScope.launch {
            try {
                updateRepository.registerAlphaInvitation(invitationCode)
            } catch (_: InvalidInvitationException) {
                _alphaAccessError.value = "邀请码无效或已不可用，请检查后重试。"
            } catch (_: ChannelNotAllowedException) {
                _alphaAccessError.value = "邀请码无效或已不可用，请检查后重试。"
            } catch (error: RateLimitedException) {
                _alphaAccessError.value = "请求过于频繁，请在 ${error.retryAfterSeconds} 秒后重试。"
            } catch (_: IOException) {
                _alphaAccessError.value = "暂时无法验证 Alpha 资格，请检查网络后重试。"
            } catch (_: Exception) {
                _alphaAccessError.value = "Alpha 资格验证失败，请稍后重试。"
            } finally {
                _alphaAccessBusy.value = false
            }
        }
    }

    fun retryAlphaEligibility() {
        if (BuildConfig.CNB_UPDATE_CHANNEL != "alpha" || _alphaAccessBusy.value) return
        _alphaAccessError.value = null
        _alphaAccessBusy.value = true
        viewModelScope.launch {
            try {
                updateRepository.verifyAlphaEligibility(force = true)
            } finally {
                _alphaAccessBusy.value = false
            }
        }
    }

    fun loadCurrentUser() {
        if (!_isLoggedIn.value) return
        viewModelScope.launch {
            _loading.value = true
            try {
                val currentUser = repository.getCurrentUser()
                _currentUser.value = currentUser
                AppDiagnostics.record(
                    "profile",
                    "用户 ${currentUser.username} avatar=${imageReferenceSummary(currentUser.avatar)}",
                )
            } catch (_: Exception) {
                _error.value = "加载用户信息失败，请检查网络或重新登录。"
            } finally {
                _loading.value = false
            }
        }
    }

    /**
     * 发起设备授权登录：申请授权会话 -> 打开浏览器 -> 按服务端 interval 轮询令牌。
     */
    fun loginWithCNB() {
        if (_isAuthorizing.value || _loading.value) return
        _error.value = null
        _isAuthorizing.value = true
        authorizationJob = viewModelScope.launch {
            val authorization = try {
                // requestDeviceAuthorization 使用 OkHttp 同步请求，不能在主线程执行。
                withContextIo { oauthManager.requestDeviceAuthorization() }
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

            if (!_isAuthorizing.value) return@launch

            _deviceAuthorization.value = DeviceAuthorizationUiState(
                userCode = authorization.userCode,
                verificationUriComplete = authorization.verificationUriComplete,
            )
            pendingAuthorization = authorization
            authorizationJob = null

            try {
                openDeviceVerificationPage(getApplication(), authorization.verificationUriComplete)
            } catch (_: ActivityNotFoundException) {
                // 设备授权不强依赖浏览器唤起：界面会展示授权链接与 user_code，可手动打开。
                AppDiagnostics.record("oauth-ui", "系统没有可用浏览器，保留手动授权入口", DiagnosticLevel.WARN)
            }

            startPolling(authorization)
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

    private fun startPolling(authorization: DeviceAuthorization) {
        pollingJob?.cancel()
        pollingJob = viewModelScope.launch {
            val intervalMillis = authorization.intervalSeconds.coerceAtLeast(1L) * 1_000L
            var waitMillis = intervalMillis
            val deadline = System.currentTimeMillis() + authorization.expiresInSeconds * 1_000L

            while (System.currentTimeMillis() < deadline) {
                delay(waitMillis)
                val result = try {
                    withContextIo { oauthManager.pollDeviceToken(authorization) }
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
                when (result) {
                    is DeviceTokenResult.Authorized -> {
                        oauthManager.persistToken(result.token)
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
        viewModelScope.launch {
            val authorization = pendingAuthorization
            authorizationJob?.cancel()
            authorizationJob = null
            pollingJob?.cancel()
            pendingAuthorization = null
            try {
                if (authorization != null) {
                    withContextIo { oauthManager.cancelDeviceAuthorization(authorization) }
                }
                oauthManager.revoke()
            } finally {
                _deviceAuthorization.value = null
                _isLoggedIn.value = false
                _currentUser.value = null
                _error.value = null
            }
        }
    }

    fun clearError() {
        _error.value = null
    }

    override fun onCleared() {
        authorizationJob?.cancel()
        pollingJob?.cancel()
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
