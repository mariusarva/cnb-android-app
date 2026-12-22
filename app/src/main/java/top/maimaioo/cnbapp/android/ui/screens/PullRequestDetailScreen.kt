package top.maimaioo.cnbapp.android.ui.screens

import top.maimaioo.cnbapp.android.ui.components.MarkdownContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.Commit
import top.maimaioo.cnbapp.android.data.model.Note
import top.maimaioo.cnbapp.android.data.model.NpcRepositoryEntry
import top.maimaioo.cnbapp.android.data.model.commentIdentity
import top.maimaioo.cnbapp.android.data.model.PullRequestStatistics
import top.maimaioo.cnbapp.android.network.ChangedFile
import top.maimaioo.cnbapp.android.ui.format.rememberDeviceTimeZone
import top.maimaioo.cnbapp.android.ui.format.formatLineChanges
import top.maimaioo.cnbapp.android.ui.components.CnbBadge
import top.maimaioo.cnbapp.android.ui.components.CnbPill
import top.maimaioo.cnbapp.android.ui.components.CnbSolidCard
import top.maimaioo.cnbapp.android.ui.components.CommentComposer
import top.maimaioo.cnbapp.android.ui.comments.SubmittedCommentDraftEffect
import top.maimaioo.cnbapp.android.ui.components.CommentCard
import top.maimaioo.cnbapp.android.ui.navigation.Routes
import top.maimaioo.cnbapp.android.utils.CnbBuildTarget
import top.maimaioo.cnbapp.android.ui.components.FileDiffDialog
import top.maimaioo.cnbapp.android.ui.mentions.commentMentionCandidates
import top.maimaioo.cnbapp.android.ui.mentions.combineCommentMentionCandidates
import top.maimaioo.cnbapp.android.ui.mentions.userCommentMentionCandidates
import top.maimaioo.cnbapp.android.ui.viewmodel.UserMentionsViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.UserMentionsViewModelFactory
import top.maimaioo.cnbapp.android.ui.viewmodel.NpcMentionsViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.NpcMentionsViewModelFactory
import top.maimaioo.cnbapp.android.ui.viewmodel.PullRequestDetailViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.PullRequestDetailViewModelFactory
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar

/**
 * PR 详情页：PR 概览、提交、文件变更和评论。
 */
@Composable
fun PullRequestDetailScreen(repoPath: String, number: Int, navController: NavController) {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as CNBApplication
    val viewModel: PullRequestDetailViewModel = viewModel(factory = PullRequestDetailViewModelFactory(app))
    val npcViewModel: NpcMentionsViewModel = viewModel(
        factory = NpcMentionsViewModelFactory(app.apiRepository.npcCatalog, app::refreshNpcCatalog),
    )
    val userMentionsViewModel: UserMentionsViewModel = viewModel(
        factory = UserMentionsViewModelFactory(app.apiRepository),
    )
    val npcState by npcViewModel.state.collectAsState()
    val userMentionsState by userMentionsViewModel.state.collectAsState()
    val pr by viewModel.pr.collectAsState()
    val comments by viewModel.comments.collectAsState()
    val npcCandidates = remember(npcState.entries) { commentMentionCandidates(npcState.entries) }
    val userCandidates = remember(userMentionsState.currentUser, userMentionsState.users, pr, comments) {
        userCommentMentionCandidates(
            buildList {
                userMentionsState.currentUser?.let(::add)
                addAll(userMentionsState.users)
                pr?.author?.let(::add)
                addAll(pr?.assignees.orEmpty())
                addAll(comments.mapNotNull { it.author })
            },
        )
    }
    val mentionCandidates = remember(userCandidates, npcCandidates) {
        combineCommentMentionCandidates(userCandidates, npcCandidates)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(repoPath, number) { viewModel.load(repoPath, number) }
    LaunchedEffect(Unit) { userMentionsViewModel.loadCurrentUser() }

    val commits by viewModel.commits.collectAsState()
    val files by viewModel.files.collectAsState()
    val statistics by viewModel.statistics.collectAsState()
    val loading by viewModel.loading.collectAsState()
    val commitsLoading by viewModel.commitsLoading.collectAsState()
    val filesLoading by viewModel.filesLoading.collectAsState()
    val error by viewModel.error.collectAsState()
    val commitsError by viewModel.commitsError.collectAsState()
    val filesError by viewModel.filesError.collectAsState()
    val commentsLoading by viewModel.commentsLoading.collectAsState()
    val commentsRefreshing by viewModel.commentsRefreshing.collectAsState()
    val submittingComment by viewModel.submittingComment.collectAsState()
    val submittedComment by viewModel.submittedComment.collectAsState()
    val commentsError by viewModel.commentsError.collectAsState()
    val commentSubmissionError by viewModel.commentSubmissionError.collectAsState()
    val timeZone = rememberDeviceTimeZone()

    var selectedTab by rememberSaveable(repoPath, number) { mutableStateOf(0) }
    val tabLoading = when (selectedTab) { 1 -> commitsLoading; 2 -> filesLoading; else -> loading }
    val tabError = when (selectedTab) { 1 -> commitsError; 2 -> filesError; else -> error }
    val tabEmpty = when (selectedTab) { 1 -> commits.isEmpty(); 2 -> files.isEmpty(); else -> pr == null }
    var commentText by rememberSaveable(repoPath, number, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue())
    }
    var commentWorkMode by rememberSaveable(repoPath, number) { mutableStateOf(false) }
    SubmittedCommentDraftEffect(repoPath, number, submittedComment, commentText, commentWorkMode) {
        commentText = TextFieldValue()
    }
    val tabs = listOf("概览", "提交", "文件", "评论")

    LaunchedEffect(repoPath, number, selectedTab, lifecycleOwner) {
        viewModel.loadTab(repoPath, number, selectedTab)
        if (selectedTab == PR_COMMENTS_TAB_INDEX) {
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                viewModel.observeComments(repoPath, number)
            }
        }
    }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "PR #$number",
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (selectedTab != PR_COMMENTS_TAB_INDEX) {
                        IconButton(
                            onClick = { viewModel.loadTab(repoPath, number, selectedTab, force = true) },
                            enabled = !tabLoading,
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = "刷新 PR 详情")
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (selectedTab == PR_COMMENTS_TAB_INDEX) {
                CommentComposer(
                    attachmentTarget = top.maimaioo.cnbapp.android.data.model.CommentAttachmentTarget(repoPath, number, pullRequest = true),
                    candidates = mentionCandidates,
                    candidatesLoading = npcState.loading,
                    candidatesError = npcState.error,
                    onMentionRequested = { npcViewModel.load() },
                    onRefreshCandidates = { npcViewModel.load(force = true) },
                    onSearchUser = userMentionsViewModel::search,
                    userLookupQuery = userMentionsState.lookupQuery,
                    userLookupLoading = userMentionsState.lookupLoading,
                    userLookupError = userMentionsState.lookupError,
                    value = commentText,
                    workMode = commentWorkMode,
                    onWorkModeChange = {
                        commentWorkMode = it
                        viewModel.clearCommentSubmissionError()
                    },
                    onValueChange = {
                        commentText = it
                        viewModel.clearCommentSubmissionError()
                    },
                    onSend = {
                        val submittedText = commentText.text
                        val submittedWorkMode = commentWorkMode
                        viewModel.addComment(repoPath, number, submittedText, submittedWorkMode)
                    },
                    enabled = true,
                    sending = submittingComment,
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            TabRow(selectedTabIndex = selectedTab) {
                tabs.forEachIndexed { index, tab ->
                    Tab(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        text = { Text(tab) }
                    )
                }
            }

            if (selectedTab != PR_COMMENTS_TAB_INDEX && tabError != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tabError.orEmpty(), modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                    TextButton(
                        onClick = { viewModel.loadTab(repoPath, number, selectedTab, force = true) },
                        enabled = !tabLoading,
                    ) { Text("重试") }
                }
            }

            if (selectedTab != PR_COMMENTS_TAB_INDEX && tabLoading && tabEmpty) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                return@Column
            }

            when (selectedTab) {
                0 -> PROverview(
                    pr, statistics,
                    statisticsLoading = filesLoading || commitsLoading,
                    statisticsFailed = filesError != null || commitsError != null,
                    onRetryStatistics = { viewModel.loadStatistics(repoPath, number) },
                )
                1 -> PRCommits(commits)
                2 -> PRFiles(files)
                PR_COMMENTS_TAB_INDEX -> PRComments(
                    repoPath = repoPath,
                    comments = comments,
                    npcEntries = npcState.entries,
                    loading = commentsLoading,
                    error = commentsError,
                    submissionError = commentSubmissionError,
                    timeZone = timeZone,
                    canRefresh = !submittingComment && !commentsRefreshing,
                    onRetry = { viewModel.loadComments(repoPath, number, force = true) },
                    onOpenBuild = { target ->
                        navController.navigate(Routes.buildDetail(target.repoPath, target.sn)) {
                            launchSingleTop = true
                        }
                    },
                )
            }
        }
    }
}

private const val PR_COMMENTS_TAB_INDEX = 3

@Composable
private fun PRComments(
    repoPath: String,
    comments: List<Note>,
    npcEntries: List<NpcRepositoryEntry>,
    loading: Boolean,
    error: String?,
    submissionError: String?,
    timeZone: java.util.TimeZone,
    canRefresh: Boolean,
    onRetry: () -> Unit,
    onOpenBuild: (CnbBuildTarget) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "pr-comments-header") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "评论 (${comments.size})",
                    modifier = Modifier.weight(1f),
                    fontWeight = FontWeight.Medium,
                )
                IconButton(onClick = onRetry, enabled = !loading && canRefresh) {
                    Icon(Icons.Filled.Refresh, contentDescription = "刷新评论")
                }
            }
        }

        if (submissionError != null) {
            item(key = "pr-comment-submit-error") {
                Text(submissionError, color = MaterialTheme.colorScheme.error)
            }
        }

        if (loading && comments.isEmpty()) {
            item(key = "pr-comments-loading") {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }
        } else if (error != null) {
            item(key = "pr-comments-error") {
                Column {
                    Text(error, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onRetry, enabled = !loading && canRefresh) { Text("重试") }
                }
            }
        } else if (comments.isEmpty()) {
            item(key = "pr-comments-empty") {
                Text("暂无评论", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        items(comments, key = { it.commentIdentity() }) { note ->
            CommentCard(note, timeZone, npcEntries, repoPath, onOpenBuild)
        }
    }
}

@Composable
private fun PROverview(
    pr: top.maimaioo.cnbapp.android.data.model.PullRequest?,
    statistics: PullRequestStatistics,
    statisticsLoading: Boolean,
    statisticsFailed: Boolean,
    onRetryStatistics: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        pr?.let { p ->
            item {
                CnbSolidCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(p.title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(8.dp))
                        CnbPill(text = "${p.source_branch ?: p.head?.ref.orEmpty()} → ${p.target_branch ?: p.base?.ref.orEmpty()}")
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "作者 @${p.author?.username ?: ""} · 状态 ${p.state}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val description = p.description ?: p.body
                        if (!description.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            MarkdownContent(description, repoPath = p.repo?.path)
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CnbBadge(if (statistics.changedFiles == null) "— 行改动"
                                else formatLineChanges(statistics.additions, statistics.deletions))
                            CnbBadge("${statistics.changedFiles ?: "—"} 文件")
                            CnbBadge("${statistics.commits ?: "—"} 提交")
                        }
                        if (statisticsLoading) {
                            Text("正在更新统计…", style = MaterialTheme.typography.bodySmall)
                        } else if (statisticsFailed) {
                            Text("部分统计未能加载", color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = onRetryStatistics) { Text("重试统计") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PRCommits(commits: List<Commit>) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(commits, key = { it.id }) { commit ->
            CnbSolidCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 14.dp) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(commit.displayTitle, fontWeight = FontWeight.Medium)
                    Text(
                        text = commit.displayShortId,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun PRFiles(files: List<ChangedFile>) {
    var selectedFile by remember { mutableStateOf<ChangedFile?>(null) }
    selectedFile?.let { FileDiffDialog(it, onDismiss = { selectedFile = null }) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 接口可能返回同名文件记录；本页一次性加载，使用位置键保留全部变更并避免键冲突。
        items(files) { file ->
            CnbSolidCard(onClick = { selectedFile = file }, modifier = Modifier.fillMaxWidth(), cornerRadius = 14.dp) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(file.filename, fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${file.status} · ${formatLineChanges(file.additions, file.deletions)}",
                            modifier = Modifier.weight(1f),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text("查看修改", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}
