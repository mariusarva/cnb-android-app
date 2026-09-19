package top.maimaioo.cnbapp.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import top.maimaioo.cnbapp.android.ui.navigation.CNBAuthGraph
import top.maimaioo.cnbapp.android.ui.theme.CNBTheme
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModelFactory

/**
 * 主 Activity，承载 Compose 导航图。
 */
class MainActivity : ComponentActivity() {

    private val authViewModel: AuthViewModel by viewModels {
        AuthViewModelFactory(application as CNBApplication)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CNBTheme {
                CNBAuthGraph(authViewModel)
            }
        }
        // 处理初始 Deep Link（冷启动时的 OAuth 回调）
        if (intent?.data != null) {
            authViewModel.handleOAuthCallback(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // 处理 CNB OAuth Deep Link 回调
        authViewModel.handleOAuthCallback(intent)
    }

    override fun onResume() {
        super.onResume()
        authViewModel.onHostResumed()
    }
}
