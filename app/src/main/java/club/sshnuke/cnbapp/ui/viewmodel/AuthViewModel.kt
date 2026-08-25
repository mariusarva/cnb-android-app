package club.sshnuke.cnbapp.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.sshnuke.cnbapp.BuildConfig
import club.sshnuke.cnbapp.CNBApplication
import club.sshnuke.cnbapp.auth.OAuthManager
import club.sshnuke.cnbapp.data.model.User
import club.sshnuke.cnbapp.repository.CNBApiRepository
import club.sshnuke.cnbapp.wx.WeChatHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * 认证 ViewModel：管理登录态、CNB OAuth 与微信登录。
 */
class AuthViewModel(app: Application) : AndroidViewModel(app) {

    private val oauthManager = OAuthManager((app as CNBApplication).tokenStore)
    private val repository: CNBApiRepository = app.apiRepository

    private val _isLoggedIn = MutableStateFlow(app.tokenStore.isLoggedIn)
    val isLoggedIn: StateFlow<Boolean> = _isLoggedIn

    private val _currentUser = MutableStateFlow<User?>(null)
    val currentUser: StateFlow<User?> = _currentUser

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    init {
        if (_isLoggedIn.value) {
            loadCurrentUser()
        }
        setupWeChatCallback()
    }

    /** 微信授权回调绑定 */
    private fun setupWeChatCallback() {
        WeChatHelper.onAuthResult = { code ->
            if (code != null) {
                // 微信授权成功，将 code 交给后端换取微信身份
                // 此处演示：引导用户完成 CNB OAuth 绑定
                _error.value = "微信授权成功（code=$code），请继续使用 CNB 账号授权完成登录"
            }
        }
    }

    /** 加载当前用户信息 */
    fun loadCurrentUser() {
        if (!_isLoggedIn.value) return
        viewModelScope.launch {
            _loading.value = true
            try {
                val user = repository.getCurrentUser()
                _currentUser.value = user
            } catch (e: Exception) {
                _error.value = e.message ?: "加载用户信息失败"
            } finally {
                _loading.value = false
            }
        }
    }

    /** 发起 CNB OAuth 登录（系统浏览器打开授权页） */
    fun loginWithCNB() {
        oauthManager.openAuthPage(getApplication())
    }

    /** 发起微信登录 */
    fun loginWithWeChat() {
        val sent = WeChatHelper.instance.sendAuthRequest()
        if (!sent) {
            _error.value = "微信未安装或登录失败，请使用 CNB 账号登录"
        }
    }

    /** 处理 Deep Link 回调（OAuth code） */
    fun handleOAuthCallback(intent: Intent?) {
        intent ?: return
        val uri = intent.data ?: return
        if (uri.scheme != "cnbapp" || uri.host != "oauth") return

        val code = uri.getQueryParameter("code")
        if (code.isNullOrBlank()) {
            _error.value = "授权失败：未获取到授权码"
            return
        }
        viewModelScope.launch {
            _loading.value = true
            try {
                oauthManager.exchangeCode(code)
                _isLoggedIn.value = true
                loadCurrentUser()
            } catch (e: Exception) {
                _error.value = e.message ?: "授权登录失败"
            } finally {
                _loading.value = false
            }
        }
    }

    /** 退出登录 */
    fun logout() {
        viewModelScope.launch {
            oauthManager.revoke()
            _isLoggedIn.value = false
            _currentUser.value = null
        }
    }

    /** 清除错误 */
    fun clearError() {
        _error.value = null
    }
}

class AuthViewModelFactory(
    private val app: CNBApplication
) : androidx.lifecycle.ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
        return AuthViewModel(app) as T
    }
}
