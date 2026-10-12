package top.maimaioo.cnbapp.android.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import top.maimaioo.cnbapp.android.ui.screens.CodeBrowserScreen
import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.ui.screens.AlphaAccessScreen
import top.maimaioo.cnbapp.android.ui.screens.BuildDetailScreen
import top.maimaioo.cnbapp.android.ui.screens.IssueDetailScreen
import top.maimaioo.cnbapp.android.ui.screens.LoginScreen
import top.maimaioo.cnbapp.android.ui.screens.MainScreen
import top.maimaioo.cnbapp.android.ui.screens.PullRequestDetailScreen
import top.maimaioo.cnbapp.android.ui.screens.RepoDetailScreen
import top.maimaioo.cnbapp.android.ui.screens.GroupReposScreen
import top.maimaioo.cnbapp.android.ui.screens.UpdateScreen
import top.maimaioo.cnbapp.android.repository.AlphaEligibilityState
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.UpdateViewModel
import androidx.lifecycle.viewmodel.compose.viewModel

/**
 * 认证根导航：根据登录态进入登录页或主界面。
 */
@Composable
fun CNBAuthGraph(authViewModel: AuthViewModel) {
    if (BuildConfig.CNB_UPDATE_CHANNEL == "alpha") {
        val updateViewModel: UpdateViewModel = viewModel()
        val updateState by updateViewModel.state.collectAsState()
        if (updateState.alphaEligibility != AlphaEligibilityState.Eligible) {
            AlphaAccessScreen(updateViewModel)
            return
        }
    }

    val navController = rememberNavController()
    val app = LocalContext.current.applicationContext as CNBApplication
    val isLoggedIn by authViewModel.isLoggedIn.collectAsState()
    val currentRoute = navController.currentBackStackEntryAsState().value?.destination?.route

    val startDestination = if (isLoggedIn) Routes.MAIN else Routes.LOGIN

    // 登录态变化时自动跳转；Alpha 包在进入这里前已经完成资格验证。
    LaunchedEffect(isLoggedIn) {
        if (isLoggedIn) app.startNpcPreloading() else app.stopNpcPreloading()
        val targetRoute = if (isLoggedIn) Routes.MAIN else Routes.LOGIN
        if (currentRoute == targetRoute) return@LaunchedEffect

        if (isLoggedIn) {
            navController.navigate(Routes.MAIN) {
                popUpTo(navController.graph.startDestinationId) { inclusive = true }
                launchSingleTop = true
            }
        } else {
            navController.navigate(Routes.LOGIN) {
                popUpTo(navController.graph.startDestinationId) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    NavHost(
        navController = navController,
        startDestination = startDestination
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
        composable(
            Routes.REPO_DETAIL,
            arguments = listOf(
                androidx.navigation.navArgument("secret") {
                    type = androidx.navigation.NavType.BoolType
                    defaultValue = false
                },
            ),
        ) { entry ->
            val repoPath = entry.arguments?.getString("repoPath").orEmpty()
            val isSecretRepository = entry.arguments?.getBoolean("secret") ?: false
            RepoDetailScreen(repoPath, isSecretRepository, navController)
        }
        composable(
            Routes.GROUP_REPOS,
            arguments = listOf(
                androidx.navigation.navArgument("groupPath") {
                    type = androidx.navigation.NavType.StringType
                },
            ),
        ) { entry ->
            val groupPath = entry.arguments?.getString("groupPath").orEmpty()
            GroupReposScreen(groupPath, navController)
        }
        composable(
            Routes.BUILD_DETAIL,
            arguments = listOf(
                androidx.navigation.navArgument("repoPath") {
                    type = androidx.navigation.NavType.StringType
                },
                androidx.navigation.navArgument("sn") {
                    type = androidx.navigation.NavType.StringType
                },
            ),
        ) { entry ->
            val repoPath = entry.arguments?.getString("repoPath").orEmpty()
            val sn = entry.arguments?.getString("sn").orEmpty()
            BuildDetailScreen(repoPath, sn, navController)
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
                androidx.navigation.navArgument("repoPath") { type = androidx.navigation.NavType.StringType }
            )
        ) { entry ->
            val repoPath = entry.arguments?.getString("repoPath").orEmpty()
            CodeBrowserScreen(repoPath, ref = "", path = "", navController)
        }
    }
}
