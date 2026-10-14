package top.maimaioo.cnbapp.android.ui.screens

import android.content.Intent
import android.net.Uri
import java.net.URLEncoder
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.*
import top.maimaioo.cnbapp.android.ui.components.PullRequestRow
import top.maimaioo.cnbapp.android.ui.components.RepositoryFeedback
import top.maimaioo.cnbapp.android.ui.format.formatBuildTimestamp
import top.maimaioo.cnbapp.android.ui.format.rememberDeviceTimeZone
import top.maimaioo.cnbapp.android.ui.format.visibilityLabel
import top.maimaioo.cnbapp.android.ui.navigation.Routes
import top.maimaioo.cnbapp.android.ui.viewmodel.*

/** 仓库详情按标签读取，独立分页、重试和保留滚动位置。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepoDetailScreen(repoPath: String, isSecretRepository: Boolean, navController: NavController) {
    val context = LocalContext.current
    val viewModel: RepoDetailViewModel = viewModel(factory = RepoDetailViewModelFactory(context.applicationContext as CNBApplication))
    var selectedTab by rememberSaveable(repoPath) { mutableStateOf(RepositoryTab.OVERVIEW) }
    var showTags by rememberSaveable(repoPath) { mutableStateOf(false) }
    var issueFilter by rememberSaveable(repoPath) { mutableStateOf("open") }
    var pullFilter by rememberSaveable(repoPath) { mutableStateOf("open") }
    LaunchedEffect(repoPath, isSecretRepository) { viewModel.load(repoPath, isSecretRepository) }
    LaunchedEffect(selectedTab, showTags, issueFilter, pullFilter) {
        viewModel.selectTab(selectedTab, showTags, issueFilter, pullFilter)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val savedStateHandle = (lifecycleOwner as? NavBackStackEntry)?.savedStateHandle
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME, lifecycleOwner = lifecycleOwner) {
        if (savedStateHandle?.remove<Boolean>("issue-list-dirty") == true) viewModel.refreshIssues(repoPath)
    }

    val repo by viewModel.repo.collectAsState()
    val overviewLoading by viewModel.loading.collectAsState()
    val overviewError by viewModel.error.collectAsState()
    val overviewCanRetry by viewModel.canRetry.collectAsState()
    val secret by viewModel.secretRepository.collectAsState()
    val commits by viewModel.commits.collectAsState()
    val branches by viewModel.branches.collectAsState()
    val tags by viewModel.tags.collectAsState()
    val issues by viewModel.issues(issueFilter).collectAsState()
    val pulls by viewModel.pulls(pullFilter).collectAsState()
    val activePage = when (selectedTab) {
        RepositoryTab.OVERVIEW -> null
        RepositoryTab.COMMITS -> commits
        RepositoryTab.BRANCHES -> if (showTags) tags else branches
        RepositoryTab.ISSUES -> issues
        RepositoryTab.PULLS -> pulls
    }
    val scrollStates = rememberSaveableStateHolder()
    val timeZone = rememberDeviceTimeZone()
    val openCode: (String?) -> Unit = { ref -> navController.navigate(Routes.codeBrowser(repoPath, ref)) }

    Scaffold(topBar = {
        TopAppBar(title = { Text(repoPath, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            } },
            actions = {
                if (!isSecretRepository && !secret) IconButton(onClick = viewModel::refresh,
                    enabled = if (repo == null || activePage == null) !overviewLoading && overviewCanRetry
                    else !activePage.loading && activePage.canRetry) {
                    Icon(Icons.Default.Refresh, contentDescription = "刷新当前标签")
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primary,
                titleContentColor = MaterialTheme.colorScheme.onPrimary,
                navigationIconContentColor = MaterialTheme.colorScheme.onPrimary,
                actionIconContentColor = MaterialTheme.colorScheme.onPrimary))
    }) { padding ->
        if (isSecretRepository || secret) {
            SecretRepositoryNotice(repoPath, Modifier.fillMaxSize().padding(padding),
                onOpenInBrowser = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(secretRepositoryWebUrl(repoPath)))) },
                onBack = { navController.popBackStack() })
        } else Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            ScrollableTabRow(selectedTabIndex = selectedTab.ordinal, edgePadding = 0.dp) {
                RepositoryTab.entries.forEach { tab ->
                    Tab(selected = selectedTab == tab, onClick = { selectedTab = tab }, text = { Text(tab.label) })
                }
            }
            if (repo == null) {
                Box(modifier = Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                    if (overviewError != null) RepositoryFeedback(overviewError.orEmpty(), !overviewLoading && overviewCanRetry, viewModel::retry)
                    else CircularProgressIndicator()
                }
            } else {
                when (selectedTab) {
                    RepositoryTab.BRANCHES -> RepositoryFilters(showTags, "分支", "标签") { showTags = it }
                    RepositoryTab.ISSUES -> RepositoryFilters(issueFilter == "closed", "开启", "关闭") { issueFilter = if (it) "closed" else "open" }
                    RepositoryTab.PULLS -> RepositoryFilters(pullFilter == "closed", "开启", "关闭 / 已合并") { pullFilter = if (it) "closed" else "open" }
                    else -> Unit
                }
                val scrollKey = when (selectedTab) {
                    RepositoryTab.BRANCHES -> "branches:$showTags"
                    RepositoryTab.ISSUES -> "issues:$issueFilter"
                    RepositoryTab.PULLS -> "pulls:$pullFilter"
                    else -> selectedTab.name
                }
                scrollStates.SaveableStateProvider(scrollKey) {
                    when (selectedTab) {
                        RepositoryTab.OVERVIEW -> RepositoryOverview(repo!!, overviewLoading, overviewError, overviewCanRetry,
                            viewModel::retry, { openCode(repo?.default_branch) },
                            { path -> navController.navigate(Routes.repoDetail(path)) })
                        RepositoryTab.COMMITS -> RepositoryPagedList(commits, "暂无提交", Commit::id, viewModel::loadMore, viewModel::retry) { commit ->
                            Card(modifier = Modifier.fillMaxWidth().clickable { openCode(commit.id) }) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(commit.displayTitle, fontWeight = FontWeight.Medium)
                                    Text(listOf(commit.displayShortId, commit.displayAuthor).filter(String::isNotBlank).joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall)
                                    formatBuildTimestamp(commit.committed_date ?: commit.commit?.committer?.date
                                        ?: commit.authored_date ?: commit.commit?.author?.date, timeZone)?.let {
                                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text("浏览此版本", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                        RepositoryTab.BRANCHES -> if (showTags) {
                            RepositoryPagedList(tags, "暂无标签", Tag::name, viewModel::loadMore, viewModel::retry) { tag ->
                                RepositoryRefCard(tag.name, tag.commit?.displayShortId, "标签", { openCode(tag.name) })
                            }
                        } else {
                            RepositoryPagedList(branches, "暂无分支", Branch::name, viewModel::loadMore, viewModel::retry) { branch ->
                                val labels = listOfNotNull("默认分支".takeIf { branch.name == repo?.default_branch }, "受保护".takeIf { branch.protected })
                                RepositoryRefCard(branch.name, branch.commit?.displayShortId, labels.joinToString(" · "), { openCode(branch.name) })
                            }
                        }
                        RepositoryTab.ISSUES -> RepositoryPagedList(issues, "暂无${if (issueFilter == "open") "开启" else "关闭"} Issue",
                            Issue::number, viewModel::loadMore, viewModel::retry) { issue ->
                            IssueRow(issue, showRepository = false) { issue.number.toIntOrNull()?.let {
                                navController.navigate(Routes.issueDetail(repoPath, it))
                            } }
                        }
                        RepositoryTab.PULLS -> RepositoryPagedList(pulls, "暂无${if (pullFilter == "open") "开启" else "关闭或已合并"} PR",
                            PullRequest::number, viewModel::loadMore, viewModel::retry) { pull ->
                            val target = pull.targetRepoPath(repoPath)
                            PullRequestRow(PullRequestListItem(target, pull), timeZone, showRepository = false) {
                                pull.number.toIntOrNull()?.let { navController.navigate(Routes.pullRequestDetail(target, it)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RepositoryFilters(second: Boolean, firstLabel: String, secondLabel: String, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FilterChip(selected = !second, onClick = { onChange(false) }, label = { Text(firstLabel) })
        FilterChip(selected = second, onClick = { onChange(true) }, label = { Text(secondLabel) })
    }
}

@Composable
private fun <T> RepositoryPagedList(state: RepositoryPageState<T>, emptyText: String, identity: (T) -> String,
    onMore: () -> Unit, onRetry: () -> Unit, content: @Composable (T) -> Unit) {
    LazyColumn(modifier = Modifier.fillMaxSize().testTag("repository-page-list"), state = rememberLazyListState(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item("status") {
            if (state.loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            if (state.loaded && state.items.isNotEmpty()) Text("已加载 ${state.items.size} 项",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (state.items.isEmpty() && state.loaded && !state.loading && state.error == null) {
            item("empty") { Text(emptyText, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        // 编号和路径由 API 提供，额外位置前缀兼容异常的空标识，避免列表 key 冲突。
        itemsIndexed(state.items, key = { index, item -> "item:$index:${identity(item)}" }) { _, item -> content(item) }
        state.error?.let { message ->
            item("error") { RepositoryFeedback(message, !state.loading && state.canRetry, onRetry) }
        }
        if (state.hasMore && state.error == null) item("more") {
            TextButton(onClick = onMore, enabled = !state.loading, modifier = Modifier.fillMaxWidth()) { Text("加载更多") }
        }
    }
}

@Composable
private fun RepositoryRefCard(name: String, sha: String?, label: String, onClick: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(name, fontWeight = FontWeight.Medium)
            if (label.isNotBlank()) Text(label, style = MaterialTheme.typography.labelMedium)
            if (!sha.isNullOrBlank()) Text(sha, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("浏览代码", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun RepositoryOverview(repo: Repo, loading: Boolean, error: String?, canRetry: Boolean,
    onRetry: () -> Unit, onCode: () -> Unit, onUpstream: (String) -> Unit) {
    val timeZone = rememberDeviceTimeZone()
    LazyColumn(modifier = Modifier.fillMaxSize(), state = rememberLazyListState(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (loading) item("loading") { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
        error?.let { item("error") { RepositoryFeedback(it, !loading && canRetry, onRetry) } }
        item("repo") {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(repo.name.ifBlank { repo.path.substringAfterLast('/') }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(repo.path, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val labels = listOfNotNull(repo.visibilityLabel(), "已归档".takeIf { repo.archived }, repo.language?.takeIf(String::isNotBlank))
                    if (labels.isNotEmpty()) Text(labels.joinToString(" · "))
                    repo.description?.takeIf(String::isNotBlank)?.let { Text(it) }
                    Text("★ ${repo.star_count}    ⑂ ${repo.fork_count}")
                    repo.default_branch?.takeIf(String::isNotBlank)?.let { Text("默认分支：$it") }
                    repo.license?.takeIf(String::isNotBlank)?.let { Text("许可证：$it") }
                    formatBuildTimestamp(repo.created_at, timeZone)?.let { Text("创建于 $it", style = MaterialTheme.typography.bodySmall) }
                    formatBuildTimestamp(repo.last_activity ?: repo.updated_at, timeZone)?.let { Text("更新于 $it", style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        item("code") { Button(onClick = onCode, modifier = Modifier.fillMaxWidth()) { Text("浏览代码") } }
        repo.forkedFromRepo?.path?.takeIf(String::isNotBlank)?.let { path ->
            item("upstream") { OutlinedButton(onClick = { onUpstream(path) }, modifier = Modifier.fillMaxWidth()) { Text("上游仓库：$path") } }
        }
    }
}

@Composable
private fun SecretRepositoryNotice(repoPath: String, modifier: Modifier = Modifier, onOpenInBrowser: () -> Unit, onBack: () -> Unit) {
    Column(modifier = modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text("该仓库仅支持网页访问", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(12.dp))
        Text("${repoPath.trim('/')} 是受保护的密钥仓库。为保护密钥，CNB App 无法读取仓库内容、分支、提交、Issue 或合并请求。",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.height(20.dp))
        Button(onClick = onOpenInBrowser, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.OpenInBrowser, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("在浏览器中打开")
        }
        TextButton(onClick = onBack) { Text("返回") }
    }
}

internal fun secretRepositoryWebUrl(repoPath: String): String =
    "${BuildConfig.CNB_WEB_BASE_URL.trimEnd('/')}/${repoPath.trim('/').split('/', '\\').joinToString("/") { encodeWebPathSegment(it) }}"

private fun encodeWebPathSegment(value: String): String =
    URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
