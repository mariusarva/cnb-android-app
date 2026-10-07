package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.createComposeRule
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import top.maimaioo.cnbapp.android.repository.BuildLoadFailure
import top.maimaioo.cnbapp.android.repository.BuildLoadFailureKind
import top.maimaioo.cnbapp.android.ui.theme.CNBTheme

@RunWith(AndroidJUnit4::class)
class BuildFailuresDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun largeFailureListStaysOutOfTheMainViewAndScrollableInDialog() {
        val failures = (1..150).map { index ->
            BuildLoadFailure("org/repo-$index", BuildLoadFailureKind.NETWORK)
        }

        composeRule.setContent {
            CNBTheme {
                val showFailures = remember { mutableStateOf(false) }
                BuildLoadingErrorCard(
                    message = "有 150 个仓库的构建记录加载失败",
                    failedCount = failures.size,
                    retryEnabled = true,
                    onShowFailures = { showFailures.value = true },
                    onRetry = {},
                )
                if (showFailures.value) {
                    BuildFailuresDialog(failures = failures, onDismiss = { showFailures.value = false })
                }
            }
        }

        composeRule.onNodeWithText("有 150 个仓库的构建记录加载失败").assertIsDisplayed()
        composeRule.onNodeWithText("查看失败仓库 (150)").assertIsDisplayed()
        composeRule.onNodeWithText("org/repo-1").assertDoesNotExist()
        composeRule.onNodeWithText("org/repo-150").assertDoesNotExist()
        composeRule.onNodeWithText("查看失败仓库 (150)").performClick()
        composeRule.onNodeWithText("150 个仓库").assertIsDisplayed()
        composeRule.onNodeWithText("org/repo-1").assertIsDisplayed()
        composeRule.onNodeWithText("org/repo-150").assertDoesNotExist()
        composeRule.onNodeWithTag("buildFailureList")
            .performScrollToNode(hasText("org/repo-150"))
        composeRule.onNodeWithText("org/repo-150").assertIsDisplayed()
    }
}
