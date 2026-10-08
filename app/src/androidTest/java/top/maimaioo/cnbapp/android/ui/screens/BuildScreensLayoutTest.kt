package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.TimeZone
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import top.maimaioo.cnbapp.android.data.model.Build
import top.maimaioo.cnbapp.android.ui.theme.CNBTheme

@RunWith(AndroidJUnit4::class)
class BuildScreensLayoutTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var previousTimeZone: TimeZone

    @Before
    fun useShanghaiTimeZone() {
        previousTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
    }

    @After
    fun restoreTimeZone() {
        TimeZone.setDefault(previousTimeZone)
    }

    @Test
    fun buildCardShowsLocalStartTimeAndAvoidsRepeatingTheTitleAsCommit() {
        val build = Build(
            sn = "build-42",
            repo_path = "org/repo",
            title = "修复构建页",
            commit_title = "修复构建页",
            create_time = "2026-10-07T01:00:00.000Z",
            started_at = "2026-10-07T02:50:23.000Z",
            status = "success",
            duration = 120_000,
        )

        composeRule.setContent {
            CNBTheme(darkTheme = false) {
                BuildCard(build, timeZone = TimeZone.getTimeZone("Asia/Shanghai"))
            }
        }

        composeRule.onNodeWithText("修复构建页").assertIsDisplayed()
        composeRule.onNodeWithText("org/repo · build-42").assertIsDisplayed()
        composeRule.onNodeWithText("开始于 2026-10-07 10:50:23").assertIsDisplayed()
        composeRule.onNodeWithText("耗时 2m 0s").assertIsDisplayed()
        composeRule.onAllNodesWithText("修复构建页", substring = true).assertCountEquals(1)
        composeRule.onNodeWithText("创建于 2026-10-07 09:00:00").assertDoesNotExist()
    }

    @Test
    fun detailShowsCreatedStartedAndFinishedTimesInLocalTime() {
        val build = Build(
            sn = "build-42",
            repo_path = "org/repo",
            title = "修复构建页",
            status = "success",
            create_time = "2026-10-07T01:00:00.000Z",
            started_at = "2026-10-07T02:50:23.000Z",
            finished_at = "2026-10-07T03:00:23.000Z",
        )

        composeRule.setContent {
            CNBTheme(darkTheme = false) {
                BuildDetailContent(
                    build = build,
                    repoPath = "org/repo",
                    sn = "build-42",
                    stageLogs = emptyMap(),
                    stageLogLoading = emptySet(),
                    stageLogErrors = emptyMap(),
                    timeZone = TimeZone.getTimeZone("Asia/Shanghai"),
                    onLoadStageLog = { _, _, _, _ -> },
                    onOpenUrl = {},
                )
            }
        }

        composeRule.onNodeWithText("构建信息").assertIsDisplayed()
        composeRule.onNodeWithText("创建时间").assertIsDisplayed()
        composeRule.onNodeWithText("2026-10-07 09:00:00").assertIsDisplayed()
        composeRule.onNodeWithText("开始时间").assertIsDisplayed()
        composeRule.onNodeWithText("2026-10-07 10:50:23").assertIsDisplayed()
        composeRule.onNodeWithText("结束时间").assertIsDisplayed()
        composeRule.onNodeWithText("2026-10-07 11:00:23").assertIsDisplayed()
    }
}
