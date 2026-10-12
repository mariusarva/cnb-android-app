package top.maimaioo.cnbapp.android.ui.screens

import android.content.Intent
import android.net.Uri
import java.net.URLEncoder
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.data.model.Commit
import top.maimaioo.cnbapp.android.data.model.Issue
import top.maimaioo.cnbapp.android.data.model.PullRequest
import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.ui.navigation.Routes
import top.maimaioo.cnbapp.android.ui.viewmodel.RepoDetailViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.RepoDetailViewModelFactory

/**
 * 仓库详情页：概览、提交、分支、Issue、PR。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepoDetailScreen(repoPath: String, isSecretRepository: Boolean, navController: NavController) {
    val viewModel: RepoDetailViewModel = viewModel(factory = RepoDetailViewModelFactory(app()))
    LaunchedEffect(repoPath, isSecretRepository) { viewModel.load(repoPath, isSecretRepository) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val savedStateHandle = (lifecycleOwner as? NavBackStackEntry)?.savedStateHandle
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME, lifecycleOwner = lifecycleOwner) {
        // 只消费当前仓库页面的标记，返回后同步 Issue，不重复读取仓库概览等数据。
        if (savedStateHandle?.remove<Boolean>("issue-list-dirty") == true && !isSecretRepository) {
            viewModel.refreshIssues(repoPath)
        }
    }

    val repo by viewModel.repo.collectAsState()
    val branches by viewModel.branches.collectAsState()
    val tags by viewModel.tags.collectAsState()
    val commits by viewModel.commits.collectAsState()
    val issues by viewModel.issues.collectAsState()
    val issuesRefreshing by viewModel.issuesRefreshing.collectAsState()
    val issuesError by viewModel.issuesError.collectAsState()
    val pulls by viewModel.pulls.collectAsState()
    val loading by viewModel.loading.collectAsState()
    // 直接根据路由判断，避免首帧先闪过普通仓库 Tab；ViewModel 仍会再次校验并拦截请求。
    val secretRepository = isSecretRepository
    val context = LocalContext.current

    var selectedTab by rememberSaveable(repoPath) { mutableIntStateOf(0) }
    val tabs = listOf("概览", "提交", "分支", "Issue", "PR")

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(repoPath, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary,
                    navigationIconContentColor = MaterialTheme.colorScheme.onPrimary
                )
            )
        }
    ) { padding ->
        if (secretRepository) {
            SecretRepositoryNotice(
                repoPath = repoPath,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                onOpenInBrowser = {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(secretRepositoryWebUrl(repoPath))),
                    )
                },
                onBack = { navController.popBackStack() },
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                // Tab 栏
                TabRow(selectedTabIndex = selectedTab) {
                    tabs.forEachIndexed { index, tab ->
                        Tab(
                            selected = selectedTab == index,
                            onClick = { selectedTab = index },
                            text = { Text(tab) }
                        )
                    }
                }

                if (loading && repo == null) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else {
                    when (selectedTab) {
                        0 -> OverviewTab(repo, repoPath, navController)
                        1 -> CommitsTab(commits)
                        2 -> BranchesTab(branches, tags)
                        3 -> IssuesTab(
                            issues,
                            repoPath,
                            navController,
                            issuesRefreshing,
                            issuesError,
                            onRetry = { viewModel.refreshIssues(repoPath) },
                        )
                        4 -> PullsTab(pulls, repoPath, navController)
                    }
                }
            }
        }
    }
}

@Composable
private fun SecretRepositoryNotice(
    repoPath: String,
    modifier: Modifier = Modifier,
    onOpenInBrowser: () -> Unit,
    onBack: () -> Unit,
) {
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "该仓库仅支持网页访问",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "${repoPath.trim('/')} 是受保护的密钥仓库。为保护密钥，CNB App 无法读取仓库内容、分支、提交、Issue 或合并请求。",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(20.dp))
        Button(onClick = onOpenInBrowser, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.OpenInBrowser, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("在浏览器中打开")
        }
        TextButton(onClick = onBack) {
            Text("返回")
        }
    }
}

internal fun secretRepositoryWebUrl(repoPath: String): String =
    "${BuildConfig.CNB_WEB_BASE_URL.trimEnd('/')}/${repoPath.trim('/').split('/', '\\').joinToString("/") { encodeWebPathSegment(it) }}"

private fun encodeWebPathSegment(value: String): String =
    URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

// ============ 概览 ============
@Composable
private fun OverviewTab(repo: top.maimaioo.cnbapp.android.data.model.Repo?, repoPath: String, navController: NavController) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        repo?.let { r ->
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(r.name, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        if (!r.description.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(r.description, fontSize = 14.sp)
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text("★ ${r.star_count}")
                            Text("⑂ ${r.fork_count}")
                            Text(r.language ?: "")
                        }
                    }
                }
            }
        }

        item {
            Button(
                onClick = { navController.navigate(Routes.codeBrowser(repoPath)) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("浏览代码")
            }
        }
    }
}

// ============ 提交 ============
@Composable
private fun CommitsTab(commits: List<Commit>) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(commits, key = { it.id }) { commit ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(commit.displayTitle, fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${commit.displayShortId} · ${commit.displayAuthor}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

// ============ 分支 ============
@Composable
private fun BranchesTab(branches: List<top.maimaioo.cnbapp.android.data.model.Branch>, tags: List<top.maimaioo.cnbapp.android.data.model.Tag>) {
    var showTags by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            FilterChip(selected = !showTags, onClick = { showTags = false }, label = { Text("分支") })
            FilterChip(selected = showTags, onClick = { showTags = true }, label = { Text("标签") })
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (showTags) {
                items(tags, key = { it.name }) { tag ->
                    Text(tag.name, modifier = Modifier.padding(vertical = 6.dp))
                }
            } else {
                items(branches, key = { it.name }) { branch ->
                    Text(branch.name, modifier = Modifier.padding(vertical = 6.dp))
                }
            }
        }
    }
}

// ============ Issue ============
@Composable
private fun IssuesTab(
    issues: List<Issue>,
    repoPath: String,
    navController: NavController,
    refreshing: Boolean,
    error: String?,
    onRetry: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        error?.let { message ->
            item {
                Column {
                    Text(message, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onRetry, enabled = !refreshing) { Text("重试同步 Issue") }
                }
            }
        }
        items(issues, key = { it.number }) { issue ->
            IssueRow(issue, showRepository = false) {
                issue.number.toIntOrNull()?.let { number ->
                    navController.navigate(Routes.issueDetail(repoPath, number))
                }
            }
        }
    }
}

// ============ PR ============
@Composable
private fun PullsTab(pulls: List<PullRequest>, repoPath: String, navController: NavController) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(pulls, key = { it.number }) { pr ->
            pr.number.toIntOrNull()?.let { number ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { navController.navigate(Routes.pullRequestDetail(repoPath, number)) }
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(pr.title, fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "#${pr.number} · ${pr.state} · ${pr.source_branch ?: pr.head?.ref.orEmpty()} → ${pr.target_branch ?: pr.base?.ref.orEmpty()}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun app() = androidx.compose.ui.platform.LocalContext.current.applicationContext as top.maimaioo.cnbapp.android.CNBApplication
