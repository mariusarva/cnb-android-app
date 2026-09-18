package top.maimaioo.cnbapp.android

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
    }
}
