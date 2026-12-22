package top.maimaioo.cnbapp.android.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.ui.components.cnbLayerBackdrop
import top.maimaioo.cnbapp.android.ui.components.ksu.CnbFloatingBottomBar
import top.maimaioo.cnbapp.android.ui.components.ksu.CnbFloatingBottomBarItem
import top.maimaioo.cnbapp.android.ui.components.rememberCnbPageBackdrop
import top.maimaioo.cnbapp.android.ui.theme.BottomBarState
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.PullRequestListViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.WorkbenchViewModel
import top.yukonga.miuix.kmp.basic.FloatingNavigationBar
import top.yukonga.miuix.kmp.basic.FloatingNavigationBarItem
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.theme.MiuixTheme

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
 * 主界面：内容全屏铺底 + KernelSU 风浮动玻璃底栏（采样背后列表）+ 各功能 Tab。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    navController: NavController,
    authViewModel: AuthViewModel,
    pullRequestViewModel: PullRequestListViewModel,
    workbench: WorkbenchViewModel,
) {
    val tabs = mainTabs().filter { BottomBarState.isVisible(it.route) }
        .ifEmpty { mainTabs().take(1) }
    // 离开主界面进入详情时保留所在 Tab，返回后恢复原列表而不是重新选中首页。
    var selectedTab by rememberSaveable { mutableStateOf(tabs.first().route) }
    // 当前选中 Tab 被隐藏时回退到首个可见 Tab。
    val currentRoute = if (tabs.any { it.route == selectedTab }) selectedTab else tabs.first().route
    LaunchedEffect(currentRoute) { if (selectedTab != currentRoute) selectedTab = currentRoute }
    val tabStates = rememberSaveableStateHolder()
    val scrollBehavior = MiuixScrollBehavior()
    val pageBackdrop = rememberCnbPageBackdrop()
    // 详情仍由导航栈逐级返回；主标签先回首页（首页被隐藏则回首个可见 Tab），首页交给系统退出。
    val homeRoute = if (tabs.any { it.route == "home" }) "home" else tabs.first().route
    BackHandler(enabled = selectedTab != "home") { selectedTab = homeRoute }
    LaunchedEffect(currentRoute) { AppDiagnostics.record("navigation", "main_tab=$currentRoute") }
    Box(Modifier.fillMaxSize()) {
        MiuixScaffold(
            topBar = {
                TopAppBar(
                    title = tabs.firstOrNull { it.route == currentRoute }?.label ?: "CNB",
                    largeTitle = tabs.firstOrNull { it.route == currentRoute }?.label ?: "CNB",
                    scrollBehavior = scrollBehavior,
                )
            },
        ) { innerPadding ->
            // 内容层全屏铺底（不占位底栏），玻璃胶囊悬浮其上采样真实列表内容。
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = innerPadding.calculateTopPadding())
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .cnbLayerBackdrop(pageBackdrop),
            ) {
                tabStates.SaveableStateProvider(currentRoute) {
                    when (currentRoute) {
                        "home" -> HomeScreen(navController, authViewModel, workbench)
                        "repos" -> ReposScreen(navController, authViewModel, workbench)
                        "issues" -> CollaborationScreen(navController, authViewModel, pullRequestViewModel)
                        "builds" -> BuildsScreen(navController, authViewModel)
                        "profile" -> ProfileScreen(navController, authViewModel)
                    }
                }
            }
        }
        // 底栏悬浮在录制子树之外；宽度随可见项数收敛，最多 480dp。
        val barModifier = Modifier
            .align(Alignment.BottomCenter)
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .widthIn(max = min(480.dp, (tabs.size * 84 + 56).dp))
        if (pageBackdrop != null) {
            CnbFloatingBottomBar(
                modifier = barModifier,
                selectedIndex = tabs.indexOfFirst { it.route == currentRoute }.coerceAtLeast(0),
                onSelected = { idx -> tabs.getOrNull(idx)?.let { selectedTab = it.route } },
                backdrop = pageBackdrop,
                tabsCount = tabs.size,
                isBlurEnabled = true,
            ) { activate ->
                tabs.forEachIndexed { idx, tab ->
                    val selected = currentRoute == tab.route
                    val color = if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface
                    CnbFloatingBottomBarItem(
                        selected = selected,
                        onClick = { activate(idx) },
                    ) {
                        Icon(
                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                            contentDescription = tab.label,
                            tint = color,
                            modifier = Modifier.size(24.dp),
                        )
                        Text(
                            text = tab.label,
                            color = color,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        } else {
            FloatingNavigationBar(
                modifier = barModifier,
                color = MiuixTheme.colorScheme.surfaceContainer,
                cornerRadius = 28.dp,
                showDivider = false,
            ) {
                tabs.forEach { tab ->
                    FloatingNavigationBarItem(
                        selected = currentRoute == tab.route,
                        onClick = { selectedTab = tab.route },
                        icon = if (currentRoute == tab.route) tab.selectedIcon else tab.unselectedIcon,
                        label = tab.label,
                    )
                }
            }
        }
    }
}
