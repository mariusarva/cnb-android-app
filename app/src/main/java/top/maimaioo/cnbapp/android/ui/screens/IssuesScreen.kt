package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavController
import kotlinx.coroutines.flow.distinctUntilChanged
import top.maimaioo.cnbapp.android.data.model.Issue
import top.maimaioo.cnbapp.android.data.model.listIdentity
import top.maimaioo.cnbapp.android.ui.format.formatBuildTimestamp
import top.maimaioo.cnbapp.android.ui.format.rememberDeviceTimeZone
import top.maimaioo.cnbapp.android.ui.format.rememberIssueTabLabel
import top.maimaioo.cnbapp.android.ui.navigation.Routes
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.MainViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.PullRequestListItem
import top.maimaioo.cnbapp.android.ui.viewmodel.PullRequestListViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.PullRequestRepositoryFailure
import top.maimaioo.cnbapp.android.ui.viewmodel.PullRequestScope
import top.maimaioo.cnbapp.android.ui.viewmodel.pullRequestFailureReason
import top.maimaioo.cnbapp.android.repository.PullRequestPeriod
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics

internal fun filterIssueLists(
    assignedOpen: List<Issue>,
    assignedClosed: List<Issue>,
    createdOpen: List<Issue>,
    createdClosed: List<Issue>,
    includeAssigned: Boolean,
    includeCreated: Boolean,
    includeOpen: Boolean,
    includeClosed: Boolean,
): List<Issue> {
    val allCategories = !includeAssigned && !includeCreated
    val allStates = !includeOpen && !includeClosed
    val candidates = buildList {
        if (allCategories || includeAssigned) {
            addAll(assignedOpen)
            addAll(assignedClosed)
        }
        if (allCategories || includeCreated) {
            addAll(createdOpen)
            addAll(createdClosed)
        }
    }

    return candidates
        .filter { issue ->
            allStates ||
                (includeOpen && issue.state.equals("open", ignoreCase = true)) ||
                (includeClosed && issue.state.equals("closed", ignoreCase = true))
        }
        .distinctBy { it.listIdentity }
        .sortedWith(
            compareBy<Issue> {
                when {
                    it.state.equals("open", ignoreCase = true) -> 0
                    it.state.equals("closed", ignoreCase = true) -> 1
                    else -> 2
                }
            }.thenByDescending { it.created_at.orEmpty() },
        )
}

internal fun filterPullRequestList(
    pullRequests: List<PullRequestListItem>,
    includeAssigned: Boolean,
    includeCreated: Boolean,
    includeOpen: Boolean,
    includeClosed: Boolean,
): List<PullRequestListItem> {
    val allCategories = !includeAssigned && !includeCreated
    val allStates = !includeOpen && !includeClosed
    return pullRequests
        .filter { item ->
            val pull = item.pullRequest
            val isOpen = pull.state.equals("open", ignoreCase = true) &&
                !pull.merged && !pull.state.equals("merged", ignoreCase = true)
            val isClosed = pull.merged || pull.state.equals("merged", ignoreCase = true) ||
                pull.state.equals("closed", ignoreCase = true)
            val matchesCategory = (allCategories && item.matchingScopes.isNotEmpty()) ||
                (includeCreated && PullRequestScope.CREATED in item.matchingScopes) ||
                (includeAssigned && PullRequestScope.ASSIGNED in item.matchingScopes)
            val matchesState = allStates || (includeOpen && isOpen) || (includeClosed && isClosed)
            matchesCategory && matchesState
        }
        .distinctBy(PullRequestListItem::identity)
        .sortedWith(
            compareBy<PullRequestListItem> {
                when {
                    it.pullRequest.merged || it.pullRequest.state.equals("merged", ignoreCase = true) -> 1
                    it.pullRequest.state.equals("open", ignoreCase = true) -> 0
                    else -> 2
                }
            }.thenByDescending {
                it.pullRequest.updated_at ?: it.pullRequest.created_at.orEmpty()
            },
        )
}

/** 协作页：在 Issue 与 Pull Request 之间切换。 */
@Composable
fun CollaborationScreen(
    navController: NavController,
    authViewModel: AuthViewModel,
    pullRequestViewModel: PullRequestListViewModel,
) {
    val mainViewModel: MainViewModel = viewModel()
    val currentUser by authViewModel.currentUser.collectAsState()
    val issueLabel = rememberIssueTabLabel()
    var selectedSection by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(selectedSection) {
        AppDiagnostics.record("navigation", "collaboration_section=${if (selectedSection == 0) "issue" else "pr"}")
    }

    LaunchedEffect(selectedSection, currentUser?.username) {
        if (selectedSection == 0) {
            mainViewModel.refreshIssues()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (selectedSection == 0) mainViewModel.refreshIssues()
    }
    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = selectedSection) {
            Tab(
                selected = selectedSection == 0,
                onClick = { selectedSection = 0 },
                text = { Text(issueLabel) },
            )
            Tab(
                selected = selectedSection == 1,
                onClick = { selectedSection = 1 },
                text = { Text("PR") },
            )
        }

        if (selectedSection == 0) {
            IssueListContent(mainViewModel, navController)
        } else {
            PullRequestListContent(
                viewModel = pullRequestViewModel,
                currentUsername = currentUser?.username.orEmpty(),
                navController = navController,
            )
        }
    }
}

@Composable
private fun IssueListContent(mainViewModel: MainViewModel, navController: NavController) {
    val assignedOpenIssues by mainViewModel.assignedOpenIssues.collectAsState()
    val assignedClosedIssues by mainViewModel.assignedClosedIssues.collectAsState()
    val createdOpenIssues by mainViewModel.createdOpenIssues.collectAsState()
    val createdClosedIssues by mainViewModel.createdClosedIssues.collectAsState()
    val issuesRefreshing by mainViewModel.issuesRefreshing.collectAsState()
    val issuesError by mainViewModel.issuesError.collectAsState()
    var includeAssigned by rememberSaveable { mutableStateOf(false) }
    var includeCreated by rememberSaveable { mutableStateOf(false) }
    var includeOpen by rememberSaveable { mutableStateOf(true) }
    var includeClosed by rememberSaveable { mutableStateOf(false) }

    val issues = filterIssueLists(
        assignedOpen = assignedOpenIssues,
        assignedClosed = assignedClosedIssues,
        createdOpen = createdOpenIssues,
        createdClosed = createdClosedIssues,
        includeAssigned = includeAssigned,
        includeCreated = includeCreated,
        includeOpen = includeOpen,
        includeClosed = includeClosed,
    )

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = includeAssigned,
                    onClick = { includeAssigned = !includeAssigned },
                    label = { Text("分配给我", maxLines = 1) },
                )
                FilterChip(
                    selected = includeCreated,
                    onClick = { includeCreated = !includeCreated },
                    label = { Text("我创建的", maxLines = 1) },
                )
                FilterChip(
                    selected = includeOpen,
                    onClick = { includeOpen = !includeOpen },
                    label = { Text("开启", maxLines = 1) },
                )
                FilterChip(
                    selected = includeClosed,
                    onClick = { includeClosed = !includeClosed },
                    label = { Text("关闭", maxLines = 1) },
                )
            }
            IconButton(
                onClick = mainViewModel::refreshIssues,
                enabled = !issuesRefreshing,
            ) {
                if (issuesRefreshing) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Filled.Refresh, contentDescription = "刷新 Issue")
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (issuesError != null && issues.isEmpty()) {
                item {
                    Column(modifier = Modifier.padding(top = 24.dp)) {
                        Text(issuesError.orEmpty(), color = MaterialTheme.colorScheme.error)
                        TextButton(
                            onClick = mainViewModel::refreshIssues,
                            enabled = !issuesRefreshing,
                        ) { Text("重试") }
                    }
                }
            } else if (issuesRefreshing && issues.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
            } else if (issues.isEmpty()) {
                item {
                    Text(
                        text = "没有符合筛选条件的 Issue",
                        modifier = Modifier.padding(top = 32.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(issues, key = { it.listIdentity }) { issue ->
                IssueRow(issue) {
                    val repoPath = issue.repo?.path.orEmpty()
                    val number = issue.number.toIntOrNull()
                    if (repoPath.isNotBlank() && number != null) {
                        navController.navigate(Routes.issueDetail(repoPath, number))
                    }
                }
            }
        }
    }
}

@Composable
private fun PullRequestListContent(
    viewModel: PullRequestListViewModel,
    currentUsername: String,
    navController: NavController,
) {
    val pullRequests by viewModel.pullRequests.collectAsState()
    val loading by viewModel.loading.collectAsState()
    val loadingMore by viewModel.loadingMore.collectAsState()
    val hasMore by viewModel.hasMore.collectAsState()
    val error by viewModel.error.collectAsState()
    val failures by viewModel.failedRepositories.collectAsState()
    val timePeriod by viewModel.timePeriod.collectAsState()
    val timeZone = rememberDeviceTimeZone()
    val listState = rememberLazyListState()
    var includeAssigned by rememberSaveable { mutableStateOf(false) }
    var includeCreated by rememberSaveable { mutableStateOf(false) }
    var includeOpen by rememberSaveable { mutableStateOf(true) }
    var includeClosed by rememberSaveable { mutableStateOf(false) }
    var showFailureDetails by rememberSaveable { mutableStateOf(false) }
    var showPeriodMenu by remember { mutableStateOf(false) }

    val visiblePullRequests = filterPullRequestList(
        pullRequests = pullRequests,
        includeAssigned = includeAssigned,
        includeCreated = includeCreated,
        includeOpen = includeOpen,
        includeClosed = includeClosed,
    )

    val canLoadMore = hasMore && !loading && !loadingMore
    LaunchedEffect(listState, canLoadMore, visiblePullRequests.size) {
        snapshotFlow {
            val layout = listState.layoutInfo
            val lastVisibleIndex = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
            layout.totalItemsCount > 0 && lastVisibleIndex >= layout.totalItemsCount - PR_PREFETCH_DISTANCE
        }
            .distinctUntilChanged()
            .collect { isNearEnd ->
                if (isNearEnd && canLoadMore) viewModel.loadMore()
            }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    FilterChip(
                        selected = true,
                        onClick = { showPeriodMenu = true },
                        label = { Text(timePeriod.label, maxLines = 1) },
                    )
                    DropdownMenu(expanded = showPeriodMenu, onDismissRequest = { showPeriodMenu = false }) {
                        Text(
                            "按最近更新时间",
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        PullRequestPeriod.entries.forEach { period ->
                            DropdownMenuItem(
                                text = { Text(period.label) },
                                onClick = {
                                    showPeriodMenu = false
                                    viewModel.setTimePeriod(period)
                                },
                            )
                        }
                    }
                }
                FilterChip(
                    selected = includeAssigned,
                    onClick = { includeAssigned = !includeAssigned },
                    label = { Text("分配给我", maxLines = 1) },
                )
                FilterChip(
                    selected = includeCreated,
                    onClick = { includeCreated = !includeCreated },
                    label = { Text("我创建的", maxLines = 1) },
                )
                FilterChip(
                    selected = includeOpen,
                    onClick = { includeOpen = !includeOpen },
                    label = { Text("开启", maxLines = 1) },
                )
                FilterChip(
                    selected = includeClosed,
                    onClick = { includeClosed = !includeClosed },
                    label = { Text("关闭", maxLines = 1) },
                )
            }
            IconButton(
                onClick = { viewModel.refresh(currentUsername) },
                enabled = currentUsername.isNotBlank() && !loading && !loadingMore,
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = "刷新 PR")
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            state = listState,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (failures.isNotEmpty()) {
                item(key = "pull-request-failures") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${failures.size} 项 PR 加载异常",
                            modifier = Modifier.weight(1f),
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 13.sp,
                        )
                        TextButton(onClick = { showFailureDetails = true }) {
                            Text("详情")
                        }
                        TextButton(
                            onClick = viewModel::retryFailedRepositories,
                            enabled = !loading && !loadingMore,
                        ) {
                            Text("重试")
                        }
                    }
                }
            }

            if (loading && pullRequests.isEmpty()) {
                item(key = "pull-request-loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
            } else if (error != null && pullRequests.isEmpty()) {
                item(key = "pull-request-error") {
                    Column(modifier = Modifier.padding(top = 24.dp)) {
                        Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { viewModel.refresh(currentUsername) }) { Text("重试") }
                    }
                }
            } else if (visiblePullRequests.isEmpty()) {
                item(key = "pull-request-empty") {
                    Text(
                        text = when {
                            currentUsername.isBlank() -> "正在获取用户信息"
                            pullRequests.isEmpty() -> "没有 Pull Request"
                            else -> "没有符合筛选条件的 PR"
                        },
                        modifier = Modifier.padding(top = 24.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            items(visiblePullRequests, key = PullRequestListItem::identity) { item ->
                PullRequestRow(
                    item = item,
                    timeZone = timeZone,
                    onClick = {
                        item.pullRequest.number.toIntOrNull()?.let { number ->
                            navController.navigate(Routes.pullRequestDetail(item.repoPath, number))
                        }
                    },
                )
            }

            if (loadingMore) {
                item(key = "pull-request-pagination") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                }
            }
        }

        if (showFailureDetails) {
            PullRequestFailuresDialog(
                failures = failures,
                onDismiss = { showFailureDetails = false },
            )
        }
    }
}

private const val PR_PREFETCH_DISTANCE = 4

@Composable
private fun PullRequestFailuresDialog(
    failures: List<PullRequestRepositoryFailure>,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.82f),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("PR 加载失败", style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = "${failures.size} 项加载异常",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    items(failures, key = PullRequestRepositoryFailure::identity) { failure ->
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                        ) {
                            Text(
                                text = failure.repoPath,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (failure.repositoryUnavailable) pullRequestFailureReason(failure)
                                    else "${failure.scope.label} · ${failure.state.label} · 第 ${failure.page} 页 · ${pullRequestFailureReason(failure)}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            failure.requestId?.let { requestId ->
                                Spacer(modifier = Modifier.height(4.dp))
                                SelectionContainer {
                                    Text(
                                        text = "请求 ID：$requestId",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun PullRequestRow(
    item: PullRequestListItem,
    timeZone: java.util.TimeZone,
    onClick: () -> Unit,
) {
    val pullRequest = item.pullRequest
    val isOpen = pullRequest.state.equals("open", ignoreCase = true) &&
        !pullRequest.merged && !pullRequest.state.equals("merged", ignoreCase = true)
    val isMerged = pullRequest.merged || pullRequest.state.equals("merged", ignoreCase = true)
    val stateLabel = when {
        isMerged -> "已合并"
        isOpen -> "开启"
        else -> "已关闭"
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(modifier = Modifier.padding(12.dp)) {
            Icon(
                imageVector = Icons.Filled.Circle,
                contentDescription = null,
                modifier = Modifier
                    .padding(top = 4.dp)
                    .size(12.dp),
                tint = when {
                    isOpen -> Color(0xFF00A862)
                    isMerged -> MaterialTheme.colorScheme.tertiary
                    else -> Color.Gray
                },
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(pullRequest.title, fontWeight = FontWeight.Medium)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = item.repoPath,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "#${pullRequest.number} · $stateLabel · ${pullRequest.source_branch ?: pullRequest.head?.ref.orEmpty()} → ${pullRequest.target_branch ?: pullRequest.base?.ref.orEmpty()}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val updatedAt = formatBuildTimestamp(pullRequest.updated_at ?: pullRequest.created_at, timeZone)
                val author = pullRequest.author?.username.orEmpty()
                if (!updatedAt.isNullOrBlank() || author.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = listOfNotNull(author.takeIf(String::isNotBlank)?.let { "@$it" }, updatedAt)
                            .joinToString(" · "),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
fun IssueRow(issue: Issue, showRepository: Boolean = true, onClick: () -> Unit = {}) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(modifier = Modifier.padding(12.dp)) {
            Icon(
                imageVector = Icons.Filled.Circle,
                contentDescription = null,
                modifier = Modifier
                    .padding(top = 4.dp)
                    .size(12.dp),
                tint = if (issue.state == "open") Color(0xFF00A862) else Color.Gray,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(issue.title, fontWeight = FontWeight.Medium)
                Spacer(modifier = Modifier.height(4.dp))
                val repository = issue.repo?.path?.takeIf(String::isNotBlank)
                    ?: issue.repo?.name.orEmpty()
                if (showRepository && repository.isNotBlank()) {
                    Text(
                        text = repository,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                }
                Text(
                    text = "#${issue.number} · ${issue.state} · ${issue.comments} 评论",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
