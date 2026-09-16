package top.maimaioo.cnbapp.android.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import top.maimaioo.cnbapp.android.ui.screens.CodeBrowserScreen
import top.maimaioo.cnbapp.android.ui.screens.IssueDetailScreen
import top.maimaioo.cnbapp.android.ui.screens.LoginScreen
import top.maimaioo.cnbapp.android.ui.screens.MainScreen
import top.maimaioo.cnbapp.android.ui.screens.PullRequestDetailScreen
import top.maimaioo.cnbapp.android.ui.screens.RepoDetailScreen
import top.maimaioo.cnbapp.android.ui.screens.UpdateScreen
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel

/** 导航路由定义 */
object Routes {
    const val LOGIN = "login"
    const val MAIN = "main"
    const val REPO_DETAIL = "repo/{repoPath}"
    const val ISSUE_DETAIL = "issue/{repoPath}/{number}"
    const val PR_DETAIL = "pr/{repoPath}/{number}"
    const val CODE_BROWSER = "code/{repoPath}/{ref?}/{path?}"
    const val UPDATE = "update"
}

/**
 * 认证根导航：未登录进入登录页，已登录进入主界面。
 */
@Composable
fun CNBAuthGraph(authViewModel: AuthViewModel) {
    val navController = rememberNavController()
    val isLoggedIn by authViewModel.isLoggedIn.collectAsState()

    // 登录态变化时自动跳转
    LaunchedEffect(isLoggedIn) {
        if (isLoggedIn) {
            navController.navigate(Routes.MAIN) {
                popUpTo(Routes.LOGIN) { inclusive = true }
            }
        } else {
            navController.navigate(Routes.LOGIN) {
                popUpTo(Routes.MAIN) { inclusive = true }
            }
        }
    }

    NavHost(
        navController = navController,
        startDestination = if (isLoggedIn) Routes.MAIN else Routes.LOGIN
    ) {
        composable(Routes.LOGIN) {
            LoginScreen(
                authViewModel = authViewModel,
                onOpenUpdate = { navController.navigate(Routes.UPDATE) },
            )
        }
        composable(Routes.MAIN) {
            MainScreen(navController = navController, authViewModel = authViewModel)
        }
        composable(Routes.UPDATE) {
            UpdateScreen(navController = navController)
        }
        composable(Routes.REPO_DETAIL) { entry ->
            val repoPath = entry.arguments?.getString("repoPath").orEmpty()
            RepoDetailScreen(repoPath, navController)
        }
        composable(
            Routes.ISSUE_DETAIL,
            arguments = listOf(
                androidx.navigation.navArgument("repoPath") { type = androidx.navigation.NavType.StringType },
                androidx.navigation.navArgument("number") { type = androidx.navigation.NavType.IntType }
            )
        ) { entry ->
            val repoPath = entry.arguments?.getString("repoPath").orEmpty()
            val number = entry.arguments?.getInt("number") ?: 0
            IssueDetailScreen(repoPath, number, navController)
        }
        composable(
            Routes.PR_DETAIL,
            arguments = listOf(
                androidx.navigation.navArgument("repoPath") { type = androidx.navigation.NavType.StringType },
                androidx.navigation.navArgument("number") { type = androidx.navigation.NavType.IntType }
            )
        ) { entry ->
            val repoPath = entry.arguments?.getString("repoPath").orEmpty()
            val number = entry.arguments?.getInt("number") ?: 0
            PullRequestDetailScreen(repoPath, number, navController)
        }
        composable(
            Routes.CODE_BROWSER,
            arguments = listOf(
                androidx.navigation.navArgument("repoPath") { type = androidx.navigation.NavType.StringType },
                androidx.navigation.navArgument("ref") {
                    type = androidx.navigation.NavType.StringType
                    defaultValue = ""
                },
                androidx.navigation.navArgument("path") {
                    type = androidx.navigation.NavType.StringType
                    defaultValue = ""
                }
            )
        ) { entry ->
            val repoPath = entry.arguments?.getString("repoPath").orEmpty()
            val ref = entry.arguments?.getString("ref").orEmpty()
            val path = entry.arguments?.getString("path").orEmpty()
            CodeBrowserScreen(repoPath, ref, path, navController)
        }
    }
}
