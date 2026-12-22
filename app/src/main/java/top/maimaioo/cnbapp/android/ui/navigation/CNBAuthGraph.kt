package top.maimaioo.cnbapp.android.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.navigation.compose.NavHost
import top.maimaioo.cnbapp.android.ui.components.LocalMiuixBackdrop
import top.maimaioo.cnbapp.android.ui.components.LocalMiuixLayerBackdrop
import top.maimaioo.cnbapp.android.ui.components.rememberCnbLayerBackdrop
import top.yukonga.miuix.kmp.blur.Backdrop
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
import top.maimaioo.cnbapp.android.ui.screens.HomeSettingsScreen
import top.maimaioo.cnbapp.android.ui.screens.InterfaceSettingsScreen
import top.maimaioo.cnbapp.android.ui.screens.HomeLayoutScreen
import top.maimaioo.cnbapp.android.ui.screens.HomeProjectsScreen
import top.maimaioo.cnbapp.android.ui.screens.MyGroupsScreen
import top.maimaioo.cnbapp.android.ui.screens.HomeSyncScreen
import top.maimaioo.cnbapp.android.network.HomeSyncConnectivity
import top.maimaioo.cnbapp.android.ui.viewmodel.WorkbenchViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.WorkbenchCatalogViewModel
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import top.maimaioo.cnbapp.android.ui.screens.UpdateScreen
import top.maimaioo.cnbapp.android.repository.AlphaEligibilityState
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.UpdateViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.PullRequestListViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.PullRequestListViewModelFactory
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.collectLatest
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticsContent

/**
 * 认证根导航：根据登录态进入登录页或主界面。
 */
@Composable
fun CNBAuthGraph(authViewModel: AuthViewModel) {
    val app = LocalContext.current.applicationContext as CNBApplication
    val updateViewModel: UpdateViewModel = viewModel()
    val accountScope: AccountViewModelScope = viewModel()
    val isLoggedIn by authViewModel.isLoggedIn.collectAsState()
    val accountGeneration by authViewModel.accountGeneration.collectAsState()
    // Miuix Backdrop 管线：仅 API 33+ 创建，低版本为 null 全部回退旧组件。
    val layerBackdrop = rememberCnbLayerBackdrop()
    val glassBackdrop: Backdrop? = layerBackdrop
    val eligibility by app.updateRepository.alphaEligibility.collectAsState()
    val eligibleAccountGeneration by app.updateRepository.eligibleAccountGeneration.collectAsState()
    val targetRoute = resolveAuthDestination(
        isLoggedIn, BuildConfig.CNB_UPDATE_CHANNEL == "alpha", eligibility,
        eligibleAccountGeneration == accountGeneration,
    )
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(accountGeneration, isLoggedIn) {
        if (BuildConfig.CNB_UPDATE_CHANNEL == "alpha" && isLoggedIn) {
            updateViewModel.verifyAlphaOnForeground()
        }
    }
    DisposableEffect(lifecycleOwner, accountGeneration, isLoggedIn) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START && BuildConfig.CNB_UPDATE_CHANNEL == "alpha" && isLoggedIn) {
                updateViewModel.verifyAlphaOnForeground()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // 账号切换时销毁旧导航与业务 ViewModel；同一账号资格变化由路由守卫即时拦截。
    key(accountGeneration) {
        val accountOwner = remember(accountScope, accountGeneration) { accountScope.ownerFor(accountGeneration) }
        CompositionLocalProvider(
            LocalViewModelStoreOwner provides accountOwner,
            LocalMiuixLayerBackdrop provides layerBackdrop,
            LocalMiuixBackdrop provides glassBackdrop,
        ) {
            CNBAccountGraph(authViewModel, updateViewModel, targetRoute)
        }
    }
}

@Composable
private fun CNBAccountGraph(
    authViewModel: AuthViewModel,
    updateViewModel: UpdateViewModel,
    targetRoute: String,
) {
    val navController = rememberNavController()
    val app = LocalContext.current.applicationContext as CNBApplication
    // 属于当前账号导航；进入合格账号主界面即预热，PR 详情继续使用同一加载任务。
    val pullRequestViewModel: PullRequestListViewModel = viewModel(factory = PullRequestListViewModelFactory(app))
    val workbench: WorkbenchViewModel = viewModel()
    val catalog: WorkbenchCatalogViewModel = viewModel()
    val currentUser by authViewModel.currentUser.collectAsState()
    val currentEntry by navController.currentBackStackEntryAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentRoute = currentEntry?.destination?.route
    val snackbar = remember { SnackbarHostState() }
    val preferenceError by workbench.error.collectAsState()
    val homeGeneration by app.oauthManager.accountGeneration.collectAsState()
    LaunchedEffect(currentUser, homeGeneration) { workbench.bindAccount(currentUser, homeGeneration) }
    LaunchedEffect(lifecycleOwner, workbench) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            workbench.setSyncForeground(true)
            try { awaitCancellation() } finally { workbench.setSyncForeground(false) }
        }
    }
    DisposableEffect(workbench) {
        val connectivity = HomeSyncConnectivity(app) { online -> workbench.setSyncOnline(online) }
        onDispose { connectivity.close() }
    }
    LaunchedEffect(preferenceError) {
        preferenceError?.let { snackbar.showSnackbar(it); workbench.clearError() }
    }
    LaunchedEffect(workbench) {
        workbench.notices.collectLatest { notice ->
            snackbar.currentSnackbarData?.dismiss()
            if (snackbar.showSnackbar(
                if (notice.pinned) "已钉住到首页" else "已解除钉住",
                actionLabel = "撤销", duration = SnackbarDuration.Short,
            ) == SnackbarResult.ActionPerformed) {
                workbench.undoPin(notice)
            }
        }
    }
    LaunchedEffect(currentRoute, targetRoute) {
        // destination.route 是模板，禁止记录实际仓库、用户或文件参数。
        AppDiagnostics.record("navigation", "route=${currentRoute.orEmpty()} auth_destination=$targetRoute")
    }
    val canLoadPullRequests = targetRoute == Routes.MAIN &&
        (currentRoute == Routes.MAIN || currentRoute == Routes.PR_DETAIL)
    val username = currentUser?.username.orEmpty()
    LaunchedEffect(canLoadPullRequests, username, lifecycleOwner) {
        try {
            if (canLoadPullRequests && username.isNotBlank()) {
                lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    pullRequestViewModel.setActive(true, username)
                    try {
                        awaitCancellation()
                    } finally {
                        pullRequestViewModel.setActive(false)
                    }
                }
            }
        } finally {
            pullRequestViewModel.setActive(false)
        }
    }
    val startDestination = remember { targetRoute }
    val gate: @Composable () -> Unit = {
        AlphaAccessScreen(
            updateViewModel = updateViewModel,
            onSwitchAccount = authViewModel::logout,
            onOpenUpdate = {
                updateViewModel.showReleaseUpdates()
                navController.navigate(Routes.UPDATE)
            },
        )
    }
    LaunchedEffect(targetRoute) {
        val route = navController.currentDestination?.route
        val needsReset = when {
            targetRoute == Routes.LOGIN -> route != Routes.LOGIN && route != Routes.UPDATE
            targetRoute == ALPHA_ACCESS_ROUTE -> isAccountBusinessRoute(route) || route == Routes.LOGIN
            else -> route == Routes.LOGIN || route == ALPHA_ACCESS_ROUTE
        }
        if (needsReset) {
            navController.navigate(targetRoute) {
                popUpTo(navController.graph.id) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
    NavHost(
        navController = navController,
        startDestination = startDestination
    ) {
        composable(Routes.LOGIN) {
            LoginScreen(
                authViewModel = authViewModel,
                onOpenUpdate = {
                    updateViewModel.showReleaseUpdates()
                    navController.navigate(Routes.UPDATE)
                },
            )
        }
        composable(ALPHA_ACCESS_ROUTE) { gate() }
        composable(Routes.MAIN) {
            AccountBusinessContent(targetRoute, gate) {
                MainScreen(navController = navController, authViewModel = authViewModel,
                    pullRequestViewModel = pullRequestViewModel, workbench = workbench)
            }
        }
        composable(Routes.SETTINGS) {
            AccountBusinessContent(targetRoute, gate) { HomeSettingsScreen(navController, workbench) }
        }
        composable(Routes.INTERFACE_SETTINGS) {
            AccountBusinessContent(targetRoute, gate) { InterfaceSettingsScreen(navController) }
        }
        composable(Routes.DIAGNOSTICS) {
            AccountBusinessContent(targetRoute, gate) {
                if (AppDiagnostics.enabled) DiagnosticsContent(onBack = { navController.popBackStack() })
                else LaunchedEffect(Unit) { navController.popBackStack() }
            }
        }
        composable(Routes.HOME_LAYOUT) {
            AccountBusinessContent(targetRoute, gate) { HomeLayoutScreen(navController, workbench) }
        }
        composable(Routes.HOME_SYNC) {
            AccountBusinessContent(targetRoute, gate) { HomeSyncScreen(navController, workbench) }
        }
        composable(Routes.HOME_PROJECTS) {
            AccountBusinessContent(targetRoute, gate) { HomeProjectsScreen(navController, workbench, catalog) }
        }
        composable(Routes.MY_GROUPS) {
            AccountBusinessContent(targetRoute, gate) { MyGroupsScreen(navController, catalog) }
        }
        composable(Routes.UPDATE) {
            UpdateScreen(navController = navController, updateViewModel = updateViewModel,
                onSwitchAccount = {
                    authViewModel.logout()
                    navController.navigate(Routes.LOGIN) {
                        popUpTo(navController.graph.id) { inclusive = true }
                        launchSingleTop = true
                    }
                })
        }
        composable(
            Routes.REPO_DETAIL,
            arguments = listOf(
                androidx.navigation.navArgument("secret") {
                    type = androidx.navigation.NavType.BoolType
                    defaultValue = false
                },
                androidx.navigation.navArgument("tab") { type = androidx.navigation.NavType.StringType; defaultValue = "code" },
            ),
        ) { entry ->
            val repoPath = entry.arguments?.getString("repoPath").orEmpty()
            val isSecretRepository = entry.arguments?.getBoolean("secret") ?: false
            val openPulls = entry.arguments?.getString("tab") == "pulls"
            val openIssues = entry.arguments?.getString("tab") == "issues"
            AccountBusinessContent(targetRoute, gate) {
                RepoDetailScreen(repoPath, isSecretRepository, navController, openPulls = openPulls, openIssues = openIssues)
            }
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
            AccountBusinessContent(targetRoute, gate) { GroupReposScreen(groupPath, navController, workbench) }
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
            AccountBusinessContent(targetRoute, gate) { BuildDetailScreen(repoPath, sn, navController) }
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
            AccountBusinessContent(targetRoute, gate) { IssueDetailScreen(repoPath, number, navController) }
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
            AccountBusinessContent(targetRoute, gate) { PullRequestDetailScreen(repoPath, number, navController) }
        }
        composable(
            Routes.CODE_BROWSER,
            arguments = listOf(
                androidx.navigation.navArgument("repoPath") { type = androidx.navigation.NavType.StringType },
                androidx.navigation.navArgument("ref") { type = androidx.navigation.NavType.StringType; defaultValue = "" },
                androidx.navigation.navArgument("path") { type = androidx.navigation.NavType.StringType; defaultValue = "" },
            )
        ) { entry ->
            val repoPath = entry.arguments?.getString("repoPath").orEmpty()
            val ref = entry.arguments?.getString("ref").orEmpty()
            val path = entry.arguments?.getString("path").orEmpty()
            AccountBusinessContent(targetRoute, gate) { CodeBrowserScreen(repoPath, ref, path, navController) }
        }
    }
    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp,
        vertical = if (currentRoute == Routes.MAIN) 96.dp else 24.dp))
    }
}

/** 在导航跳转完成前也不创建已失去访问资格的业务页面。 */
@Composable
private fun AccountBusinessContent(
    targetRoute: String,
    gate: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    if (targetRoute == Routes.MAIN) content() else gate()
}
