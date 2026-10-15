package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import top.maimaioo.cnbapp.android.data.local.HomeLayout
import top.maimaioo.cnbapp.android.data.model.Repo
import top.maimaioo.cnbapp.android.repository.HomeProjectState
import top.maimaioo.cnbapp.android.repository.HomeSummary
import top.maimaioo.cnbapp.android.ui.theme.CNBTheme

@RunWith(AndroidJUnit4::class)
class HomeScreenLayoutTest {
    @get:Rule val composeRule = createComposeRule()
    private val first = Repo(name = "Android", path = "team/android")
    private val second = Repo(name = "Service", path = "team/service")

    @Test fun dragOrderAndUnpinWorkInBothLayoutsWithoutOpeningRepository() {
        val pinned = mutableStateOf(listOf(first, second))
        val layout = mutableStateOf(HomeLayout.CARDS)
        var opened = 0
        composeRule.setContent {
            CNBTheme {
                Box(Modifier.size(320.dp, 600.dp)) {
                    HomeContent(pinned.value, pinned.value.associate { it.path to HomeProjectState(it, loading = false) }, layout.value,
                        onOrder = { paths -> pinned.value = paths.map { path -> pinned.value.first { it.path == path } } },
                        onUnpin = { repo -> pinned.value = pinned.value.filterNot { it.path == repo.path } },
                        onOpenRepo = { opened++ }, onBuild = { _, _ -> }, onIssues = {}, onPulls = {}, onRetry = {}, onOrganizations = {})
                }
            }
        }
        composeRule.onNodeWithText("排序").performClick()
        val firstCenter = composeRule.onNodeWithTag("project-drag:${first.path}").fetchSemanticsNode().boundsInRoot.center
        val secondCenter = composeRule.onNodeWithTag("project-drag:${second.path}").fetchSemanticsNode().boundsInRoot.center
        composeRule.onNodeWithTag("project-drag:${first.path}").performTouchInput {
            swipe(center, center + Offset(0f, secondCenter.y - firstCenter.y), durationMillis = 600L)
        }
        composeRule.runOnIdle { assertEquals(listOf(second, first), pinned.value) }
        composeRule.onNodeWithText("完成").performClick()
        composeRule.onNodeWithContentDescription("解除钉住 Android").performClick()
        composeRule.runOnIdle { assertEquals(listOf(second), pinned.value); layout.value = HomeLayout.COMPACT }
        composeRule.onNodeWithContentDescription("解除钉住 Service").performClick()
        composeRule.onNodeWithText("暂无钉住的仓库").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(0, opened) }
    }

    @Test fun emptyHomeHasShortMessageAndOrganizationEntryWithoutSelectionButton() {
        var organizations = 0
        composeRule.setContent {
            CNBTheme {
                HomeContent(emptyList(), emptyMap(), HomeLayout.CARDS, onOrder = {}, onUnpin = {}, onOpenRepo = {},
                    onBuild = { _, _ -> }, onIssues = {}, onPulls = {}, onRetry = {}, onOrganizations = { organizations++ })
            }
        }
        composeRule.onNodeWithText("暂无钉住的仓库").assertIsDisplayed()
        composeRule.onNodeWithText("排序").assertDoesNotExist()
        composeRule.onNodeWithText("选择常用项目").assertDoesNotExist()
        composeRule.onNodeWithText("我的组织").performClick()
        composeRule.runOnIdle { assertEquals(1, organizations) }
    }

    @Test fun noBuildKeepsNeutralRowAndIssueFailureDoesNotBlockPullNavigation() {
        val state = mutableStateOf(HomeProjectState(first, loading = false))
        val layout = mutableStateOf(HomeLayout.CARDS)
        var issues = 0
        var pulls = 0
        var retries = 0
        composeRule.setContent {
            CNBTheme {
                HomeContent(listOf(first), mapOf(first.path to state.value), layout.value,
                    onOrder = {}, onUnpin = {}, onOpenRepo = {}, onBuild = { _, _ -> error("空构建不可点击") },
                    onIssues = { issues++ }, onPulls = { pulls++ }, onRetry = { retries++ }, onOrganizations = {})
            }
        }
        HomeLayout.entries.forEach { selected ->
            composeRule.runOnIdle { layout.value = selected; state.value = HomeProjectState(first, loading = false) }
            composeRule.onNodeWithText("暂无构建").assertIsDisplayed().assertIsNotEnabled()
            composeRule.onNodeWithText("暂无开放 Issue").performClick()
            composeRule.runOnIdle { state.value = state.value.copy(issues = HomeSummary(error = "Issue 暂不可用，点击重试")) }
            composeRule.onNodeWithText("Issue 暂不可用，点击重试").performClick()
            composeRule.onNodeWithText("暂无开放 PR").performClick()
        }
        composeRule.runOnIdle { assertEquals(2, issues); assertEquals(2, pulls); assertEquals(2, retries) }
    }

    @Test fun largeFontAndLongRepositoryNameKeepPinAndOrganizationReachable() {
        val repo = first.copy(name = "很长的仓库名称-android-client-and-service", path = "organization/long-team/android-client-and-service")
        composeRule.setContent {
            CNBTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                    Box(Modifier.size(320.dp, 420.dp)) {
                        HomeContent(listOf(repo), mapOf(repo.path to HomeProjectState(repo, loading = false)), HomeLayout.COMPACT,
                            onOrder = {}, onUnpin = {}, onOpenRepo = {}, onBuild = { _, _ -> }, onIssues = {}, onPulls = {}, onRetry = {}, onOrganizations = {})
                    }
                }
            }
        }
        composeRule.onNodeWithContentDescription("解除钉住 ${repo.name}").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("我的组织").performScrollTo().assertIsDisplayed()
    }

    @Test fun organizationEntryAlignsToBottomForEmptyAndShortHomesInBothLayouts() {
        val pinned = mutableStateOf(emptyList<Repo>())
        val layout = mutableStateOf(HomeLayout.CARDS)
        var bottomPadding = 0f
        composeRule.setContent {
            bottomPadding = with(LocalDensity.current) { 16.dp.toPx() }
            CNBTheme {
                Box(Modifier.size(320.dp, 600.dp).testTag("home-viewport")) {
                    HomeContent(pinned.value, pinned.value.associate { it.path to HomeProjectState(it, loading = false) }, layout.value,
                        onOrder = {}, onUnpin = {}, onOpenRepo = {}, onBuild = { _, _ -> }, onIssues = {}, onPulls = {}, onRetry = {}, onOrganizations = {})
                }
            }
        }
        fun assertFooterAtBottom() {
            val viewport = composeRule.onNodeWithTag("home-viewport").fetchSemanticsNode().boundsInRoot
            val footer = composeRule.onNodeWithTag("home-organizations").fetchSemanticsNode().boundsInRoot
            assertEquals(viewport.bottom - bottomPadding, footer.bottom, 1f)
            val scroll = composeRule.onNodeWithTag("pinned-project-list").fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange]
            assertEquals(0f, scroll.maxValue(), 0f)
        }
        assertFooterAtBottom()
        HomeLayout.entries.forEach { selected ->
            composeRule.runOnIdle { pinned.value = listOf(first); layout.value = selected }
            assertFooterAtBottom()
        }
    }

    @Test fun organizationEntryScrollsAfterProjectsWhenHomeOverflows() {
        val repos = List(6) { first.copy(name = "Android $it", path = "team/android-$it") }
        val layout = mutableStateOf(HomeLayout.CARDS)
        composeRule.setContent {
            CNBTheme {
                Box(Modifier.size(320.dp, 420.dp)) {
                    HomeContent(repos, repos.associate { it.path to HomeProjectState(it, loading = false) }, layout.value,
                        onOrder = {}, onUnpin = {}, onOpenRepo = {}, onBuild = { _, _ -> }, onIssues = {}, onPulls = {}, onRetry = {}, onOrganizations = {})
                }
            }
        }
        HomeLayout.entries.forEach { selected ->
            composeRule.runOnIdle { layout.value = selected }
            composeRule.onNodeWithTag("pinned-project-list").performScrollToIndex(0)
            composeRule.onNodeWithText("我的组织").assertIsNotDisplayed()
            composeRule.onNodeWithTag("pinned-project-list").performScrollToNode(hasText("我的组织"))
            composeRule.onNodeWithText("我的组织").assertIsDisplayed()
            val scroll = composeRule.onNodeWithTag("pinned-project-list").fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange]
            assertTrue(scroll.value() > 0f)
        }
    }
}
