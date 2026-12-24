package top.maimaioo.cnbapp.android.ui.screens

import android.content.Intent
import android.net.Uri
import java.net.URLEncoder
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import top.maimaioo.cnbapp.android.ui.components.CnbBadge
import top.maimaioo.cnbapp.android.ui.components.CnbPill
import top.maimaioo.cnbapp.android.ui.components.CnbSolidCard
import top.maimaioo.cnbapp.android.ui.components.PullRequestRow
import top.maimaioo.cnbapp.android.ui.components.cnbTintSurface
import top.maimaioo.cnbapp.android.ui.components.RepositoryFeedback
import top.maimaioo.cnbapp.android.ui.components.RepositoryRefSelector
import top.maimaioo.cnbapp.android.ui.components.RepositoryRefSheet
import top.maimaioo.cnbapp.android.ui.format.formatBuildTimestamp
import top.maimaioo.cnbapp.android.ui.format.rememberDeviceTimeZone
import top.maimaioo.cnbapp.android.ui.format.visibilityLabel
import top.maimaioo.cnbapp.android.ui.navigation.Routes
import top.maimaioo.cnbapp.android.ui.viewmodel.*
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar

/** 仓库详情按标签读取，独立分页、重试和保留滚动位置。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepoDetailScreen(repoPath: String, isSecretRepository: Boolean, navController: NavController, openPulls: Boolean = false, openIssues: Boolean = false) {
    val context = LocalContext.current
    val app = context.applicationContext as CNBApplication
    val viewModel: RepoDetailViewModel = viewModel(factory = RepoDetailViewModelFactory(app))
    val codeViewModel: CodeBrowserViewModel = viewModel(factory = CodeBrowserViewModelFactory(app))
    var selectedTab by rememberSaveable(repoPath) {
        mutableStateOf(when {
            openIssues -> RepositoryTab.ISSUES
            openPulls -> RepositoryTab.PULLS
            else -> RepositoryTab.CODE
        })
    }
    var issueFilter by rememberSaveable(repoPath) { mutableStateOf("open") }
    var pullFilter by rememberSaveable(repoPath) { mutableStateOf("open") }
    var showCommitBranches by rememberSaveable(repoPath) { mutableStateOf(false) }
    var showInfo by rememberSaveable(repoPath) { mutableStateOf(false) }
    var relTag by rememberSaveable(repoPath) { mutableStateOf<String?>(null) }
    LaunchedEffect(repoPath, isSecretRepository) { viewModel.load(repoPath, isSecretRepository) }
    LaunchedEffect(selectedTab, issueFilter, pullFilter) {
        viewModel.selectTab(selectedTab, issueFilter, pullFilter)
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
    val codeState by codeViewModel.state.collectAsState()
    val defaultBranch = repo?.default_branch?.takeIf(String::isNotBlank) ?: codeState.defaultBranch
    LaunchedEffect(repoPath, repo != null, isSecretRepository, secret, selectedTab) {
        if (repo == null || isSecretRepository || secret) {
            codeViewModel.clear()
            showInfo = false
            showCommitBranches = false
        } else if (selectedTab == RepositoryTab.CODE) codeViewModel.open(repoPath, null, null)
    }
    val commits by viewModel.commits.collectAsState()
    val commitRef by viewModel.commitRef.collectAsState()
    val branches by viewModel.branches.collectAsState()
    val issues by viewModel.issues(issueFilter).collectAsState()
    val pulls by viewModel.pulls(pullFilter).collectAsState()
    val releasesList by viewModel.releases.collectAsState()
    val releasesLoading by viewModel.releasesLoading.collectAsState()
    val releasesError by viewModel.releasesError.collectAsState()
    val activePage = when (selectedTab) {
        RepositoryTab.CODE -> null
        RepositoryTab.COMMITS -> commits
        RepositoryTab.ISSUES -> issues
        RepositoryTab.PULLS -> pulls
        RepositoryTab.RELEASES -> null
    }
    val scrollStates = rememberSaveableStateHolder()
    val timeZone = rememberDeviceTimeZone()
    val openCode: (String?) -> Unit = { ref -> navController.navigate(Routes.codeBrowser(repoPath, ref)) }
    val exit: () -> Unit = { navController.popBackStack() }
    val onBack: () -> Unit = {
        if (showInfo) showInfo = false
        else if (selectedTab == RepositoryTab.RELEASES && relTag != null) relTag = null
        else if (repo == null || selectedTab != RepositoryTab.CODE || isSecretRepository || secret || !codeViewModel.navigateBack()) exit()
    }
    BackHandler(onBack = onBack)

    Scaffold(topBar = {
        SmallTopAppBar(title = repoPath,
            navigationIcon = { IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            } },
            actions = {
                if (!isSecretRepository && !secret) {
                    IconButton(onClick = {
                        if (repo != null && selectedTab == RepositoryTab.CODE) codeViewModel.refresh() else viewModel.refresh()
                    }, enabled = when {
                        repo == null -> !overviewLoading && overviewCanRetry
                        selectedTab == RepositoryTab.CODE -> !codeState.loading && codeState.canRetry
                        selectedTab == RepositoryTab.RELEASES -> !releasesLoading
                        else -> activePage?.let { !it.loading && it.canRetry } == true
                    }) {
                        Icon(Icons.Default.Refresh, contentDescription = "刷新当前标签")
                    }
                    IconButton(onClick = { showInfo = true }, enabled = repo != null) {
                        Icon(Icons.Default.Info, contentDescription = "仓库信息")
                    }
                }
            })
    }) { padding ->
        if (isSecretRepository || secret) {
            SecretRepositoryNotice(repoPath, Modifier.fillMaxSize().padding(padding),
                onOpenInBrowser = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(secretRepositoryWebUrl(repoPath)))) },
                onBack = { navController.popBackStack() })
        } else Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = selectedTab.ordinal, modifier = Modifier.fillMaxWidth().testTag("repository-tabs")) {
                RepositoryTab.entries.forEach { tab ->
                    Tab(selected = selectedTab == tab, onClick = { selectedTab = tab },
                        modifier = Modifier.testTag("repository-tab:${tab.name}"), text = { Text(tab.label) })
                }
            }
            if (repo == null) {
                Box(modifier = Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                    if (overviewError != null) RepositoryFeedback(overviewError.orEmpty(), !overviewLoading && overviewCanRetry, viewModel::retry)
                    else CircularProgressIndicator()
                }
            } else {
                when (selectedTab) {
                    RepositoryTab.COMMITS -> RepositoryRefSelector(commitRef, commits.canRetry,
                        { showCommitBranches = true }, testTagPrefix = "commit-ref", loading = commits.loading)
                    RepositoryTab.ISSUES -> RepositoryFilters(issueFilter == "closed", "开启", "关闭") { issueFilter = if (it) "closed" else "open" }
                    RepositoryTab.PULLS -> RepositoryFilters(pullFilter == "closed", "开启", "关闭 / 已合并") { pullFilter = if (it) "closed" else "open" }
                    RepositoryTab.RELEASES -> Unit
                    else -> Unit
                }
                val scrollKey = when (selectedTab) {
                    RepositoryTab.COMMITS -> "commits:$commitRef"
                    RepositoryTab.ISSUES -> "issues:$issueFilter"
                    RepositoryTab.PULLS -> "pulls:$pullFilter"
                    else -> selectedTab.name
                }
                scrollStates.SaveableStateProvider(scrollKey) {
                    when (selectedTab) {
                        RepositoryTab.CODE -> CodeBrowserContent(repoPath, codeViewModel, exit)
                        RepositoryTab.COMMITS -> RepositoryPagedList(commits, "暂无提交", Commit::id, viewModel::loadMore, viewModel::retry) { commit ->
                            CnbSolidCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(commit.displayTitle, fontWeight = FontWeight.Medium)
                                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f).testTag("commit-summary:${commit.id}"),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(listOf(commit.displayShortId, commit.displayAuthor).filter(String::isNotBlank).joinToString(" · "),
                                                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            formatBuildTimestamp(commit.committed_date ?: commit.commit?.committer?.date
                                                ?: commit.authored_date ?: commit.commit?.author?.date, timeZone)?.let {
                                                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                        TextButton(onClick = { openCode(commit.id) }, modifier = Modifier.testTag("commit-version:${commit.id}")) {
                                            Text("浏览此版本")
                                        }
                                    }
                                }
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
                        RepositoryTab.RELEASES -> {
                            val tag = relTag
                            if (tag == null) {
                                ReleaseListContent(
                                    repoPath = repoPath,
                                    releases = releasesList ?: emptyList(),
                                    loading = releasesLoading,
                                    error = releasesError,
                                    modifier = Modifier.fillMaxSize(),
                                    onRetry = { viewModel.retryReleases() },
                                    onOpen = { relTag = it },
                                )
                            } else {
                                ReleaseDetailContent(
                                    repoPath = repoPath,
                                    tag = tag,
                                    cached = releasesList?.firstOrNull { it.tagName == tag },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    if (showInfo && repo != null && !isSecretRepository && !secret) {
        ModalBottomSheet(onDismissRequest = { showInfo = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("仓库信息", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                IconButton(onClick = viewModel::refreshInfo, enabled = !overviewLoading && overviewCanRetry) {
                    Icon(Icons.Default.Refresh, contentDescription = "刷新仓库信息")
                }
                IconButton(onClick = { showInfo = false }) {
                    Icon(Icons.Default.Close, contentDescription = "关闭仓库信息")
                }
            }
            RepositoryInformation(repo!!.copy(default_branch = defaultBranch), overviewLoading, overviewError, overviewCanRetry,
                viewModel::refreshInfo, {
                    defaultBranch?.let { branch ->
                        if (codeState.ref == branch) codeViewModel.loadDir(null) else codeViewModel.selectRef(branch)
                    }
                    selectedTab = RepositoryTab.CODE
                    showInfo = false
                }, { path ->
                    showInfo = false
                    navController.navigate(Routes.repoDetail(path))
                }, Modifier.fillMaxWidth().weight(1f, fill = false))
        }
    }
    if (showCommitBranches && selectedTab == RepositoryTab.COMMITS && repo != null && !isSecretRepository && !secret) {
        RepositoryRefSheet(branches = branches, currentRef = commitRef, defaultBranch = defaultBranch,
            selectionEnabled = commits.canRetry, onOpen = { viewModel.openCommitBranches() },
            onMore = { viewModel.loadMoreCommitBranches() }, onRetry = { viewModel.retryCommitBranches() },
            onSelect = viewModel::selectCommitRef, onDismiss = { showCommitBranches = false }, testTagPrefix = "commit-ref")
    }
}

@Composable
private fun RepositoryFilters(second: Boolean, firstLabel: String, secondLabel: String, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CnbPill(text = firstLabel, selected = !second, onClick = { onChange(false) })
        CnbPill(text = secondLabel, selected = second, onClick = { onChange(true) })
    }
}

@Composable
private fun <T> RepositoryPagedList(state: RepositoryPageState<T>, emptyText: String, identity: (T) -> String,
    onMore: () -> Unit, onRetry: () -> Unit, content: @Composable (T) -> Unit) {
    LazyColumn(modifier = Modifier.fillMaxSize().testTag("repository-page-list"), state = rememberLazyListState(),
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (state.loading) item("loading") {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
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
private fun RepositoryInformation(repo: Repo, loading: Boolean, error: String?, canRetry: Boolean,
    onRetry: () -> Unit, onCode: () -> Unit, onUpstream: (String) -> Unit, modifier: Modifier = Modifier) {
    val timeZone = rememberDeviceTimeZone()
    LazyColumn(modifier = modifier, state = rememberLazyListState(),
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (loading) item("loading") { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
        error?.let { item("error") { RepositoryFeedback(it, !loading && canRetry, onRetry) } }
        item("repo") {
            CnbSolidCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(repo.name.ifBlank { repo.path.substringAfterLast('/') }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(repo.path, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val labels = listOfNotNull(repo.visibilityLabel(), "已归档".takeIf { repo.archived }, repo.language?.takeIf(String::isNotBlank))
                    if (labels.isNotEmpty()) Text(labels.joinToString(" · "))
                    repo.description?.takeIf(String::isNotBlank)?.let { Text(it) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        CnbBadge("★ ${repo.star_count}", containerColor = cnbTintSurface(0.07f),
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                        CnbBadge("⑂ ${repo.fork_count}", containerColor = cnbTintSurface(0.07f),
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    repo.default_branch?.takeIf(String::isNotBlank)?.let {
                        Text("默认分支：$it", modifier = Modifier.clickable(onClick = onCode), color = MaterialTheme.colorScheme.primary)
                    }
                    repo.license?.takeIf(String::isNotBlank)?.let { Text("许可证：$it") }
                    formatBuildTimestamp(repo.created_at, timeZone)?.let { Text("创建于 $it", style = MaterialTheme.typography.bodySmall) }
                    formatBuildTimestamp(repo.displayUpdatedAt, timeZone)?.let { Text("更新于 $it", style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        repo.forkedFromRepo?.path?.takeIf(String::isNotBlank)?.let { path ->
            item("upstream") { Button(onClick = { onUpstream(path) }, modifier = Modifier.fillMaxWidth()) { Text("上游仓库：$path") } }
        }
    }
}

@Composable
internal fun SecretRepositoryNotice(repoPath: String, modifier: Modifier = Modifier, onOpenInBrowser: () -> Unit, onBack: () -> Unit) {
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
