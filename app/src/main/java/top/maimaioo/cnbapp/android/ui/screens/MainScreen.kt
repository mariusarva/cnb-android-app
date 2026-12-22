package top.maimaioo.cnbapp.android.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.PullRequestListViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.WorkbenchViewModel
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.yukonga.miuix.kmp.basic.FloatingNavigationBar
import top.yukonga.miuix.kmp.basic.FloatingNavigationBarItem
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.maimaioo.cnbapp.android.ui.components.CnbGlassNavigationBar
import top.maimaioo.cnbapp.android.ui.components.LocalMiuixBackdrop
import top.maimaioo.cnbapp.android.ui.components.LocalMiuixLayerBackdrop
import top.maimaioo.cnbapp.android.ui.components.cnbLayerBackdrop
import top.maimaioo.cnbapp.android.ui.components.isGlassSupported
import top.yukonga.miuix.kmp.glass.GlassNavigationItem

/** 底部导航 Tab 定义 */
private data class BottomTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

private fun mainTabs() = listOf(
    BottomTab("home", "首页", Icons.Filled.Home, Icons.Outlined.Home),
    BottomTab("repos", "仓库", Icons.Filled.Folder, Icons.Outlined.Folder),
    BottomTab("issues", "协作", Icons.Filled.Forum, Icons.Outlined.Forum),
    BottomTab("builds", "构建", Icons.Filled.Build, Icons.Outlined.Build),
    BottomTab("profile", "我的", Icons.Filled.Person, Icons.Outlined.Person)
)

/**
 * 主界面：底部导航 + 各功能 Tab。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    navController: NavController,
    authViewModel: AuthViewModel,
    pullRequestViewModel: PullRequestListViewModel,
    workbench: WorkbenchViewModel,
) {
    val tabs = mainTabs()
    // 离开主界面进入详情时保留所在 Tab，返回后恢复原列表而不是重新选中首页。
    var selectedTab by rememberSaveable { mutableStateOf(tabs[0].route) }
    val tabStates = rememberSaveableStateHolder()
    val scrollBehavior = MiuixScrollBehavior()
    val glassBackdrop = LocalMiuixBackdrop.current
    val layerBackdrop = LocalMiuixLayerBackdrop.current
    // 详情仍由导航栈逐级返回；主标签先回首页，首页交给系统退出。
    BackHandler(enabled = selectedTab != "home") { selectedTab = "home" }
    LaunchedEffect(selectedTab) { AppDiagnostics.record("navigation", "main_tab=$selectedTab") }
    MiuixScaffold(
        topBar = {
            TopAppBar(
                title = tabs.firstOrNull { it.route == selectedTab }?.label ?: "CNB",
                largeTitle = tabs.firstOrNull { it.route == selectedTab }?.label ?: "CNB",
                scrollBehavior = scrollBehavior,
            )
        },
        bottomBar = {
            // 悬浮底栏：API 33+ 用 GlassNavigationBar 真玻璃采样 backdrop；低版本保留 FloatingNavigationBar。
            if (isGlassSupported && glassBackdrop != null) {
                CnbGlassNavigationBar(
                    items = tabs.map { tab ->
                        GlassNavigationItem(
                            icon = if (selectedTab == tab.route) tab.selectedIcon else tab.unselectedIcon,
                            label = tab.label,
                            contentDescription = tab.label,
                        )
                    },
                    selectedIndex = tabs.indexOfFirst { it.route == selectedTab }.coerceAtLeast(0),
                    onSelect = { index -> tabs.getOrNull(index)?.let { selectedTab = it.route } },
                    backdrop = glassBackdrop,
                )
            } else {
                FloatingNavigationBar(
                    color = MiuixTheme.colorScheme.surfaceContainer,
                    cornerRadius = 28.dp,
                    showDivider = false,
                ) {
                    tabs.forEach { tab ->
                        FloatingNavigationBarItem(
                            selected = selectedTab == tab.route,
                            onClick = { selectedTab = tab.route },
                            icon = if (selectedTab == tab.route) tab.selectedIcon else tab.unselectedIcon,
                            label = tab.label,
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .padding(innerPadding)
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .cnbLayerBackdrop(layerBackdrop),
        ) {
            tabStates.SaveableStateProvider(selectedTab) {
                when (selectedTab) {
                    "home" -> HomeScreen(navController, authViewModel, workbench)
                    "repos" -> ReposScreen(navController, authViewModel, workbench)
                    "issues" -> CollaborationScreen(navController, authViewModel, pullRequestViewModel)
                    "builds" -> BuildsScreen(navController, authViewModel)
                    "profile" -> ProfileScreen(navController, authViewModel)
                }
            }
        }
    }
}
