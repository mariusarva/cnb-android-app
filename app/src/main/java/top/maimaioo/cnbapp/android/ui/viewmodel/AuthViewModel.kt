package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.auth.DeviceAuthorization
import top.maimaioo.cnbapp.android.auth.DeviceAuthorizationStatus
import top.maimaioo.cnbapp.android.auth.OAuthConfigurationException
import top.maimaioo.cnbapp.android.auth.OAuthDeviceAuthorizationException
import top.maimaioo.cnbapp.android.auth.OAuthManager
import top.maimaioo.cnbapp.android.data.model.User
import top.maimaioo.cnbapp.android.repository.CNBApiRepository

/** Authentication state for CNB's public-client device authorization flow. */
class AuthViewModel(app: Application) : AndroidViewModel(app) {

    private val cnbApp = app as CNBApplication
    private val oauthManager = OAuthManager(cnbApp.tokenStore)
    private val repository: CNBApiRepository = cnbApp.apiRepository
    private var authorizationJob: Job? = null

    private val _isLoggedIn = MutableStateFlow(cnbApp.tokenStore.isLoggedIn)
    val isLoggedIn: StateFlow<Boolean> = _isLoggedIn

    private val _currentUser = MutableStateFlow<User?>(null)
    val currentUser: StateFlow<User?> = _currentUser

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _isAuthorizing = MutableStateFlow(false)
    val isAuthorizing: StateFlow<Boolean> = _isAuthorizing

    private val _deviceAuthorization = MutableStateFlow<DeviceAuthorization?>(null)
    val deviceAuthorization: StateFlow<DeviceAuthorization?> = _deviceAuthorization

    private val _authorizationStatus = MutableStateFlow<DeviceAuthorizationStatus?>(null)
    val authorizationStatus: StateFlow<DeviceAuthorizationStatus?> = _authorizationStatus

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    init {
        if (_isLoggedIn.value) loadCurrentUser()
        viewModelScope.launch {
            cnbApp.tokenStore.sessionInvalidated.collect {
                _isLoggedIn.value = false
                _currentUser.value = null
                _error.value = "登录状态已失效，请重新授权登录。"
            }
        }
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

    fun loginWithCNB() {
        if (_isAuthorizing.value || _loading.value) return
        _error.value = null
        _deviceAuthorization.value = null
        _authorizationStatus.value = null
        _isAuthorizing.value = true
        authorizationJob = viewModelScope.launch {
            try {
                val authorization = oauthManager.requestDeviceAuthorization()
                _deviceAuthorization.value = authorization
                oauthManager.pollForToken(
                    authorization = authorization,
                    onStatus = { _authorizationStatus.value = it },
                )
                _deviceAuthorization.value = null
                _authorizationStatus.value = null
                _isAuthorizing.value = false
                _isLoggedIn.value = true
                loadCurrentUser()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: OAuthConfigurationException) {
                _deviceAuthorization.value = null
                _authorizationStatus.value = null
                _isAuthorizing.value = false
                _error.value = "应用未配置 CNB client_id，请使用注入 client_id 的构建重新安装。"
            } catch (error: OAuthDeviceAuthorizationException) {
                _deviceAuthorization.value = null
                _authorizationStatus.value = null
                _isAuthorizing.value = false
                _error.value = when (error.errorCode) {
                    OAuthManager.ERROR_ACCESS_DENIED -> "你拒绝了 CNB 授权。"
                    OAuthManager.ERROR_EXPIRED_TOKEN -> "设备授权已过期，请重新发起登录。"
                    else -> "CNB 授权失败，请重试。"
                }
            } catch (_: Exception) {
                _deviceAuthorization.value = null
                _authorizationStatus.value = null
                _isAuthorizing.value = false
                _error.value = "无法连接 CNB 授权服务，请检查网络后重试。"
            }
        }
    }

    fun openDeviceAuthorization() {
        val authorization = _deviceAuthorization.value ?: return
        try {
            oauthManager.openVerificationPage(getApplication(), authorization)
        } catch (_: Exception) {
            _error.value = "无法打开 CNB 授权页面，请手动打开显示的授权地址。"
        }
    }

    fun cancelAuthorization() {
        if (!_isAuthorizing.value && _deviceAuthorization.value == null) return
        authorizationJob?.cancel()
        authorizationJob = null
        _deviceAuthorization.value = null
        _authorizationStatus.value = null
        _isAuthorizing.value = false
        _error.value = "已取消 CNB 授权。"
    }

    fun logout() {
        cancelAuthorization()
        viewModelScope.launch {
            try {
                oauthManager.revoke()
            } finally {
                _isLoggedIn.value = false
                _currentUser.value = null
                _error.value = null
            }
        }
    }

    fun clearError() {
        _error.value = null
    }
}

class AuthViewModelFactory(
    private val app: CNBApplication,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
        AuthViewModel(app) as T
}
