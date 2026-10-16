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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.PullRequestListViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.WorkbenchViewModel
import top.maimaioo.cnbapp.android.ui.components.CnbAvatar
import top.maimaioo.cnbapp.android.ui.components.cnbUserAvatarUrl
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.dp
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics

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
    val user by authViewModel.currentUser.collectAsState()
    // 详情仍由导航栈逐级返回；主标签先回首页，首页交给系统退出。
    BackHandler(enabled = selectedTab != "home") { selectedTab = "home" }
    LaunchedEffect(selectedTab) { AppDiagnostics.record("navigation", "main_tab=$selectedTab") }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = tabs.firstOrNull { it.route == selectedTab }?.label ?: "CNB",
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    if (selectedTab == "home") {
                        IconButton(onClick = { workbench.refresh() }) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "刷新常用项目")
                        }
                        user?.username?.takeIf(String::isNotBlank)?.let { username ->
                            Text(username, modifier = Modifier.widthIn(max = 120.dp).padding(start = 4.dp),
                                style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { selectedTab = "profile" }) {
                            CnbAvatar(avatarUrl = cnbUserAvatarUrl(user?.username) ?: user?.avatar,
                                identityPath = user?.username, displayName = user?.nickname ?: user?.username.orEmpty(),
                                modifier = Modifier.size(32.dp), useLogoFallback = false)
                        }
                    }
                },
                colors = if (selectedTab == "home") TopAppBarDefaults.topAppBarColors() else TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary, titleContentColor = MaterialTheme.colorScheme.onPrimary)
            )
        },
        bottomBar = {
            NavigationBar {
                tabs.forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab.route,
                        onClick = { selectedTab = tab.route },
                        icon = {
                            Icon(
                                imageVector = if (selectedTab == tab.route) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = tab.label
                            )
                        },
                        label = { Text(tab.label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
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
