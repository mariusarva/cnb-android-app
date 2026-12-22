package top.maimaioo.cnbapp.android.ui.screens

import top.maimaioo.cnbapp.android.ui.components.MarkdownContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.MaterialTheme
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
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.ui.format.formatBuildTimestamp
import top.maimaioo.cnbapp.android.ui.format.rememberDeviceTimeZone
import top.maimaioo.cnbapp.android.ui.components.CnbSolidCard
import top.maimaioo.cnbapp.android.ui.components.CommentComposer
import top.maimaioo.cnbapp.android.ui.comments.SubmittedCommentDraftEffect
import top.maimaioo.cnbapp.android.ui.components.CommentCard
import top.maimaioo.cnbapp.android.ui.navigation.Routes
import top.maimaioo.cnbapp.android.data.model.commentIdentity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import top.maimaioo.cnbapp.android.ui.components.IssueManagementCard
import top.maimaioo.cnbapp.android.ui.mentions.commentMentionCandidates
import top.maimaioo.cnbapp.android.ui.mentions.combineCommentMentionCandidates
import top.maimaioo.cnbapp.android.ui.mentions.userCommentMentionCandidates
import top.maimaioo.cnbapp.android.ui.viewmodel.NpcMentionsViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.NpcMentionsViewModelFactory
import top.maimaioo.cnbapp.android.ui.viewmodel.UserMentionsViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.UserMentionsViewModelFactory
import top.maimaioo.cnbapp.android.ui.viewmodel.IssueDetailViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.IssueDetailViewModelFactory
import top.maimaioo.cnbapp.android.utils.IssueManagementAvailability
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar

/**
 * Issue 详情页：展示内容、评论和属性；管理权限开放后启用属性编辑。
 */
@Composable
fun IssueDetailScreen(repoPath: String, number: Int, navController: NavController) {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as CNBApplication
    val viewModel: IssueDetailViewModel = viewModel(factory = IssueDetailViewModelFactory(app))
    val npcViewModel: NpcMentionsViewModel = viewModel(
        factory = NpcMentionsViewModelFactory(app.apiRepository.npcCatalog, app::refreshNpcCatalog),
    )
    val userMentionsViewModel: UserMentionsViewModel = viewModel(
        factory = UserMentionsViewModelFactory(app.apiRepository),
    )
    val npcState by npcViewModel.state.collectAsState()
    val userMentionsState by userMentionsViewModel.state.collectAsState()
    val issue by viewModel.issue.collectAsState()
    val comments by viewModel.comments.collectAsState()
    val loading by viewModel.loading.collectAsState()
    val error by viewModel.error.collectAsState()
    val commentsError by viewModel.commentsError.collectAsState()
    val commentsLoading by viewModel.commentsLoading.collectAsState()
    val updating by viewModel.updating.collectAsState()
    val updateError by viewModel.updateError.collectAsState()
    val hasChanges by viewModel.hasChanges.collectAsState()
    val commentSending by viewModel.commentSending.collectAsState()
    val submittedComment by viewModel.submittedComment.collectAsState()
    val labels by viewModel.labels.collectAsState()
    val labelsLoading by viewModel.labelsLoading.collectAsState()
    val labelsError by viewModel.labelsError.collectAsState()
    val retryAfterSeconds by viewModel.retryAfterSeconds.collectAsState()
    val npcCandidates = remember(npcState.entries) { commentMentionCandidates(npcState.entries) }
    val userCandidates = remember(userMentionsState.currentUser, userMentionsState.users, issue, comments) {
        userCommentMentionCandidates(
            buildList {
                userMentionsState.currentUser?.let(::add)
                addAll(userMentionsState.users)
                issue?.author?.let(::add)
                addAll(issue?.assignees.orEmpty())
                addAll(comments.mapNotNull { it.author })
            },
        )
    }
    val mentionCandidates = remember(userCandidates, npcCandidates) {
        combineCommentMentionCandidates(userCandidates, npcCandidates)
    }
    val assigneeCandidates = remember(userMentionsState, issue, comments) {
        if (IssueManagementAvailability.isEnabled) {
            buildList {
                addAll(issue?.assignees.orEmpty())
                userMentionsState.currentUser?.let(::add)
                issue?.author?.let(::add)
                addAll(userMentionsState.users)
                addAll(comments.mapNotNull { it.author })
            }.filter { it.username.isNotBlank() }.distinctBy { it.username.lowercase(java.util.Locale.ROOT) }
        } else {
            emptyList()
        }
    }
    LaunchedEffect(Unit) { userMentionsViewModel.loadCurrentUser() }
    LaunchedEffect(repoPath, number) { viewModel.load(repoPath, number) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(repoPath, number, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.observeComments(repoPath, number)
        }
    }

    val timeZone = rememberDeviceTimeZone()

    var commentText by rememberSaveable(repoPath, number, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue())
    }
    var commentWorkMode by rememberSaveable(repoPath, number) { mutableStateOf(false) }
    SubmittedCommentDraftEffect(repoPath, number, submittedComment, commentText, commentWorkMode) {
        commentText = TextFieldValue()
    }
    LaunchedEffect(hasChanges) {
        if (hasChanges) navController.previousBackStackEntry?.savedStateHandle?.set("issue-list-dirty", true)
    }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "Issue #$number",
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.load(repoPath, number) },
                        enabled = !loading && !updating && !commentSending && retryAfterSeconds == 0L,
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "刷新 Issue")
                    }
                },
            )
        },
        bottomBar = {
            CommentComposer(
                attachmentTarget = top.maimaioo.cnbapp.android.data.model.CommentAttachmentTarget(repoPath, number),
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
                onValueChange = { commentText = it },
                workMode = commentWorkMode,
                onWorkModeChange = {
                    commentWorkMode = it
                    viewModel.clearCommentsError()
                },
                enabled = issue != null && !updating && retryAfterSeconds == 0L,
                sending = commentSending,
                onSend = {
                    if (commentText.text.isNotBlank()) {
                        val submittedText = commentText.text
                        val submittedWorkMode = commentWorkMode
                        viewModel.addComment(repoPath, number, submittedText, submittedWorkMode)
                    }
                },
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (loading && issue == null) {
                item(key = "issue-loading") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            }
            error?.let { message ->
                item(key = "issue-error") {
                    Column {
                        Text(message, color = MaterialTheme.colorScheme.error)
                        TextButton(
                            onClick = { viewModel.load(repoPath, number) },
                            enabled = !loading && !updating && !commentSending && retryAfterSeconds == 0L,
                        ) { Text("重新加载") }
                    }
                }
            }
            if (retryAfterSeconds > 0L) {
                item(key = "issue-rate-limit") {
                    Text(
                        "请求过于频繁，${retryAfterSeconds} 秒后可重试",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // Issue 主体
            issue?.let { i ->
                item(key = "issue-content") {
                    CnbSolidCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 18.dp) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(i.title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "@${i.author?.username ?: ""} · #${i.number} · ${if (i.state == "closed") "已关闭" else "开启"}",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val description = i.description ?: i.body
                            if (!description.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(12.dp))
                                MarkdownContent(description, repoPath = repoPath)
                            }
                        }
                    }
                }
                item(key = "issue-management") {
                    IssueManagementCard(
                        issue = i,
                        enabled = IssueManagementAvailability.isEnabled &&
                            !loading && !updating && !commentSending && retryAfterSeconds == 0L,
                        saving = updating,
                        operationError = updateError,
                        onEditRequested = viewModel::clearUpdateError,
                        labels = labels,
                        labelsLoading = labelsLoading,
                        labelsError = labelsError,
                        users = assigneeCandidates,
                        userLookupLoading = userMentionsState.lookupLoading,
                        userLookupError = userMentionsState.lookupError,
                        onSearchUser = { username ->
                            if (IssueManagementAvailability.isEnabled) userMentionsViewModel.search(username)
                        },
                        onLoadLabels = { viewModel.loadLabels(repoPath) },
                        onSetState = { state, reason, onDone ->
                            viewModel.setState(repoPath, number, state, reason, onDone)
                        },
                        onSetAssignees = { usernames, onDone ->
                            viewModel.setAssignees(repoPath, number, usernames, onDone)
                        },
                        onSetLabels = { names, onDone ->
                            viewModel.setLabels(repoPath, number, names, onDone)
                        },
                        onSetPriority = { priority, onDone ->
                            viewModel.setPriority(repoPath, number, priority, onDone)
                        },
                        onSetDates = { start, end, onDone ->
                            viewModel.setDates(repoPath, number, start, end, onDone)
                        },
                    )
                }
            }

            commentsError?.let { message ->
                item(key = "issue-comments-error") {
                    Text(message, color = MaterialTheme.colorScheme.error)
                }
            }
            item(key = "issue-comments-header") {
                Text("评论 (${comments.size})", fontWeight = FontWeight.Medium)
            }
            if (commentsLoading) {
                item(key = "issue-comments-loading") {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            }

            items(comments, key = { it.commentIdentity() }) { note ->
                CommentCard(note, timeZone, npcState.entries, repoPath) { target ->
                    navController.navigate(Routes.buildDetail(target.repoPath, target.sn)) {
                        launchSingleTop = true
                    }
                }
            }
        }
    }
}
