package top.maimaioo.cnbapp.android

import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import top.maimaioo.cnbapp.android.ui.navigation.CNBAuthGraph
import top.maimaioo.cnbapp.android.ui.theme.CNBTheme
import top.maimaioo.cnbapp.android.ui.theme.BottomBarState
import top.maimaioo.cnbapp.android.ui.theme.ThemeState
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModelFactory

/**
 * 主 Activity，承载 Compose 导航图。
 *
 * 设备授权登录不需要 Deep Link 回调：授权结果由 [AuthViewModel] 轮询令牌端点拿回，
 * 所以这里不再声明自定义 Scheme 的 intent-filter。
 */
class MainActivity : ComponentActivity() {

    private val authViewModel: AuthViewModel by viewModels {
        AuthViewModelFactory(application as CNBApplication)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeState.load(applicationContext)
        BottomBarState.load(applicationContext)
        setContent {
            CNBTheme {
                val windowBackground = MaterialTheme.colorScheme.background
                SideEffect {
                    window.setBackgroundDrawable(ColorDrawable(windowBackground.toArgb()))
                }
                CNBAuthGraph(authViewModel)
            }
        }
    }
}
