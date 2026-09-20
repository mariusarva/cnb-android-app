package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import android.content.ActivityNotFoundException
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.auth.DeviceTokenResult
import top.maimaioo.cnbapp.android.auth.OAuthConfigurationException
import top.maimaioo.cnbapp.android.auth.OAuthManager
import top.maimaioo.cnbapp.android.auth.openDeviceVerificationPage
import top.maimaioo.cnbapp.android.data.model.User
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import top.maimaioo.cnbapp.android.repository.CNBApiRepository

/** CNB 设备授权登录的界面状态。 */
data class DeviceAuthorizationUiState(
    val userCode: String,
    val verificationUriComplete: String,
)

/** Authentication state for CNB's native OAuth public client. */
class AuthViewModel(app: Application) : AndroidViewModel(app) {

    private val cnbApp = app as CNBApplication
    private val oauthManager = OAuthManager(cnbApp.tokenStore)
    private val repository: CNBApiRepository = cnbApp.apiRepository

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

    private var pollingJob: Job? = null

    init {
        if (_isLoggedIn.value) loadCurrentUser()
        viewModelScope.launch {
            cnbApp.tokenStore.sessionInvalidated.collect {
                _isLoggedIn.value = false
                _currentUser.value = null
                _error.value = "登录状态已失效，请重新授权登录。"
            }
        }
        // 之前授权到一半被杀进程：清掉残留状态，避免界面卡在“等待授权”
        cnbApp.tokenStore.clearPendingAuthorization()
    }

    fun loadCurrentUser() {
        if (!_isLoggedIn.value) return
        viewModelScope.launch {
            _loading.value = true
            try {
                _currentUser.value = repository.getCurrentUser()
            } catch (_: Exception) {
                _error.value = "加载用户信息失败，请检查网络或重新登录。"
            } finally {
                _loading.value = false
            }
        }
    }

    /**
     * 发起 CNB 设备授权登录：
     * 申请设备码 -> 打开浏览器授权页 -> 后台按 interval 轮询令牌。
     */
    fun loginWithCNB() {
        if (_isAuthorizing.value || _loading.value) return
        _error.value = null
        _isAuthorizing.value = true
        viewModelScope.launch {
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

            _deviceAuthorization.value = DeviceAuthorizationUiState(
                userCode = authorization.userCode,
                verificationUriComplete = authorization.verificationUriComplete,
            )

            try {
                openDeviceVerificationPage(getApplication(), authorization.verificationUriComplete)
            } catch (_: ActivityNotFoundException) {
                // 设备授权不强依赖浏览器唤起：界面会展示授权链接与 user_code，可手动打开。
                AppDiagnostics.record("oauth-ui", "系统没有可用浏览器，保留手动授权入口", DiagnosticLevel.WARN)
            }

            startPolling(authorization.deviceCode, authorization.intervalSeconds, authorization.expiresInSeconds)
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

    private fun startPolling(deviceCode: String, intervalSeconds: Long, expiresInSeconds: Long) {
        pollingJob?.cancel()
        pollingJob = viewModelScope.launch {
            val intervalMillis = intervalSeconds.coerceAtLeast(1L) * 1_000L
            var waitMillis = intervalMillis
            val deadline = System.currentTimeMillis() + expiresInSeconds * 1_000L

            while (System.currentTimeMillis() < deadline) {
                delay(waitMillis)
                when (val result = withContextIo { oauthManager.pollDeviceToken(deviceCode) }) {
                    is DeviceTokenResult.Authorized -> {
                        oauthManager.persistToken(result.token)
                        _deviceAuthorization.value = null
                        _isAuthorizing.value = false
                        _isLoggedIn.value = true
                        loadCurrentUser()
                        return@launch
                    }
                    DeviceTokenResult.Pending -> Unit
                    DeviceTokenResult.SlowDown -> waitMillis += 5_000L
                    DeviceTokenResult.AccessDenied -> {
                        finishWithError("已取消 CNB 授权。")
                        return@launch
                    }
                    DeviceTokenResult.Expired -> {
                        finishWithError("授权码已过期，请重新发起登录。")
                        return@launch
                    }
                    is DeviceTokenResult.Failed -> {
                        finishWithError("CNB 授权登录失败：${result.error}")
                        return@launch
                    }
                }
            }
            finishWithError("授权码已过期，请重新发起登录。")
        }
    }

    fun cancelAuthorization() {
        pollingJob?.cancel()
        pollingJob = null
        _deviceAuthorization.value = null
        _isAuthorizing.value = false
    }

    private fun finishWithError(message: String) {
        pollingJob = null
        _deviceAuthorization.value = null
        _isAuthorizing.value = false
        _error.value = message
    }

    fun logout() {
        viewModelScope.launch {
            pollingJob?.cancel()
            try {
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
        pollingJob?.cancel()
        super.onCleared()
    }

    private suspend fun <T> withContextIo(block: () -> T): T = withContext(Dispatchers.IO) { block() }
}

class AuthViewModelFactory(
    private val app: CNBApplication,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
        AuthViewModel(app) as T
}
