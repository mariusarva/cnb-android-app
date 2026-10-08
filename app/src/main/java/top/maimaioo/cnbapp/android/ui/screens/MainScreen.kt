package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.ui.format.rememberIssueTabLabel
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel

/** 底部导航 Tab 定义 */
private data class BottomTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

private fun mainTabs(issueLabel: String) = listOf(
    BottomTab("home", "首页", Icons.Filled.Home, Icons.Outlined.Home),
    BottomTab("repos", "仓库", Icons.Filled.Folder, Icons.Outlined.Folder),
    BottomTab("issues", issueLabel, Icons.Filled.CheckCircle, Icons.Outlined.CheckCircle),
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
    authViewModel: AuthViewModel
) {
    val tabs = mainTabs(rememberIssueTabLabel())
    var selectedTab by remember { mutableStateOf(tabs[0].route) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = tabs.firstOrNull { it.route == selectedTab }?.label ?: "CNB",
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary
                )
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
            when (selectedTab) {
                "home" -> HomeScreen(navController, authViewModel)
                "repos" -> ReposScreen(navController, authViewModel)
                "issues" -> IssuesScreen(navController, authViewModel)
                "builds" -> BuildsScreen(navController, authViewModel)
                "profile" -> ProfileScreen(navController, authViewModel)
            }
        }
    }
}
