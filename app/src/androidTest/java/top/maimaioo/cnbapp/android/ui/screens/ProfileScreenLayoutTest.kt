package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import top.maimaioo.cnbapp.android.data.model.User
import top.maimaioo.cnbapp.android.ui.theme.CNBTheme

/** 受限可视高度模拟顶部栏与底部导航已占用空间，不改设备字体或用户账号。 */
@RunWith(AndroidJUnit4::class)
class ProfileScreenLayoutTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun shortViewportCanScrollToPageEndAndBackAndRestorePosition() {
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            CNBTheme(darkTheme = true) {
                Box(Modifier.size(width = 320.dp, height = 420.dp)) {
                    ProfileContent(
                        user = profile, loading = false, isLoggedIn = true, error = null,
                        onRetry = {}, onLogout = {}, onOpenUpdates = {}, onOpenDiagnostics = {},
                    )
                }
            }
        }
        composeRule.onNodeWithText("滚动测试账号").assertIsDisplayed()
        composeRule.onNodeWithText("退出登录").assertIsNotDisplayed()
        composeRule.onNodeWithText("CNB 第三方非官方客户端").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("退出登录").performScrollTo().assertIsDisplayed()

        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("退出登录").assertIsDisplayed()
        composeRule.onNodeWithText("滚动测试账号").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun largeFontAndLongBioStillAllowAllSettingsAndLogout() {
        var updates = 0
        var diagnostics = 0
        var logouts = 0
        var settings = 0
        composeRule.setContent {
            CNBTheme(darkTheme = false) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                    Box(Modifier.size(width = 320.dp, height = 420.dp)) {
                        ProfileContent(
                            user = profile.copy(bio = List(8) { "较长的个人简介用于验证换行后仍能访问页面底部。" }.joinToString("\n")),
                            loading = false, isLoggedIn = true, error = null,
                            onRetry = {}, onLogout = { logouts++ },
                            onOpenUpdates = { updates++ }, onOpenDiagnostics = { diagnostics++ },
                            onOpenSettings = { settings++ },
                        )
                    }
                }
            }
        }
        composeRule.onNodeWithText("设置").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithText("应用更新").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithText("诊断日志").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithText("退出登录").performScrollTo().assertIsDisplayed().performClick()
        composeRule.runOnIdle {
            assertEquals(1, updates)
            assertEquals(1, diagnostics)
            assertEquals(1, logouts)
            assertEquals(1, settings)
        }
        composeRule.onNodeWithText("滚动测试账号").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun unavailableProfileKeepsRetryAndLogoutAccessible() {
        var retries = 0
        var logouts = 0
        composeRule.setContent {
            CNBTheme {
                Box(Modifier.size(width = 320.dp, height = 300.dp)) {
                    ProfileContent(
                        user = null, loading = false, isLoggedIn = true, error = "资料暂不可用",
                        onRetry = { retries++ }, onLogout = { logouts++ },
                        onOpenUpdates = {}, onOpenDiagnostics = null,
                    )
                }
            }
        }
        composeRule.onNodeWithText("重试加载资料").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithText("退出登录").performScrollTo().assertIsDisplayed().performClick()
        composeRule.runOnIdle {
            assertEquals(1, retries)
            assertEquals(1, logouts)
        }
    }

    private companion object {
        val profile = User(username = "scroll-fixture", nickname = "滚动测试账号", bio = "会写代码，就会 CNB")
    }
}
