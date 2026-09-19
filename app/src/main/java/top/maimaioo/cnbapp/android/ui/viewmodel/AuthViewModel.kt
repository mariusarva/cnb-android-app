package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.auth.OAuthCallbackResult
import top.maimaioo.cnbapp.android.auth.OAuthConfigurationException
import top.maimaioo.cnbapp.android.auth.OAuthManager
import top.maimaioo.cnbapp.android.data.model.User
import top.maimaioo.cnbapp.android.repository.CNBApiRepository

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
        _isAuthorizing.value = true
        try {
            oauthManager.openAuthPage(getApplication())
        } catch (_: OAuthConfigurationException) {
            _isAuthorizing.value = false
            _error.value = "应用未配置 CNB client_id，请使用注入 client_id 的构建重新安装。"
        } catch (_: Exception) {
            oauthManager.clearPendingAuthorization()
            _isAuthorizing.value = false
            _error.value = "无法打开 CNB 授权页面，请检查 client_id 和浏览器设置。"
        }
    }

    fun handleOAuthCallback(intent: Intent?) {
        val result = oauthManager.validateCallback(intent?.dataString)
        if (result == OAuthCallbackResult.Ignored) return
        _isAuthorizing.value = false

        when (result) {
            OAuthCallbackResult.Ignored -> Unit
            is OAuthCallbackResult.Rejected -> {
                _error.value = "授权回调无效、已过期或已使用，请重新发起登录。"
            }
            OAuthCallbackResult.Cancelled -> {
                _error.value = "已取消 CNB 授权。"
            }
            is OAuthCallbackResult.ProviderError -> {
                _error.value = "CNB 未完成授权，请重试。"
            }
            is OAuthCallbackResult.AuthorizationCode -> exchangeCode(result.code, result.codeVerifier)
        }
    }

    /** Returning from the browser without a callback is treated as a user cancellation. */
    fun onHostResumed() {
        if (!_isAuthorizing.value) return
        oauthManager.clearPendingAuthorization()
        _isAuthorizing.value = false
        _error.value = "已取消 CNB 授权。"
    }

    private fun exchangeCode(code: String, verifier: String) {
        viewModelScope.launch {
            _loading.value = true
            try {
                oauthManager.exchangeCode(code, verifier)
                _isLoggedIn.value = true
                loadCurrentUser()
            } catch (_: Exception) {
                _isLoggedIn.value = false
                _currentUser.value = null
                _error.value = "CNB 授权登录失败，请重试。"
            } finally {
                _loading.value = false
            }
        }
    }

    fun logout() {
        viewModelScope.launch {
            try {
                oauthManager.revoke()
            } finally {
                oauthManager.clearPendingAuthorization()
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
