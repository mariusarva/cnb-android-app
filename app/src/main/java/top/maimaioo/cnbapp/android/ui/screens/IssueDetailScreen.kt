package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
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
import java.util.TimeZone
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.Note
import top.maimaioo.cnbapp.android.ui.format.formatBuildTimestamp
import top.maimaioo.cnbapp.android.ui.format.rememberDeviceTimeZone
import top.maimaioo.cnbapp.android.ui.components.CommentComposer
import top.maimaioo.cnbapp.android.ui.mentions.commentMentionCandidates
import top.maimaioo.cnbapp.android.ui.mentions.combineCommentMentionCandidates
import top.maimaioo.cnbapp.android.ui.mentions.userCommentMentionCandidates
import top.maimaioo.cnbapp.android.ui.viewmodel.NpcMentionsViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.NpcMentionsViewModelFactory
import top.maimaioo.cnbapp.android.ui.viewmodel.UserMentionsViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.UserMentionsViewModelFactory
import top.maimaioo.cnbapp.android.ui.viewmodel.IssueDetailViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.IssueDetailViewModelFactory

/**
 * Issue 详情页：展示 Issue 内容与评论，可发表评论。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IssueDetailScreen(repoPath: String, number: Int, navController: NavController) {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as CNBApplication
    val viewModel: IssueDetailViewModel = viewModel(factory = IssueDetailViewModelFactory(app))
    val npcViewModel: NpcMentionsViewModel = viewModel(
        factory = NpcMentionsViewModelFactory(app.apiRepository.npcCatalog, app::preloadNpcAvatars),
    )
    val userMentionsViewModel: UserMentionsViewModel = viewModel(
        factory = UserMentionsViewModelFactory(app.apiRepository),
    )
    val npcState by npcViewModel.state.collectAsState()
    val userMentionsState by userMentionsViewModel.state.collectAsState()
    val issue by viewModel.issue.collectAsState()
    val comments by viewModel.comments.collectAsState()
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
    LaunchedEffect(Unit) { userMentionsViewModel.loadCurrentUser() }
    LaunchedEffect(repoPath, number) { viewModel.load(repoPath, number) }

    val timeZone = rememberDeviceTimeZone()

    var commentText by rememberSaveable(repoPath, number, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue())
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Issue #$number") },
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
        },
        bottomBar = {
            CommentComposer(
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
                onSend = {
                    if (commentText.text.isNotBlank()) {
                        viewModel.addComment(repoPath, number, commentText.text) {
                            commentText = TextFieldValue()
                        }
                    }
                },
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Issue 主体
            issue?.let { i ->
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(i.title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "@${i.author?.username ?: ""} · #${i.number} · ${i.state}",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val description = i.description ?: i.body
                            if (!description.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(description, fontSize = 14.sp)
                            }
                        }
                    }
                }
            }

            item {
                Text("评论 (${comments.size})", fontWeight = FontWeight.Medium)
            }

            items(comments, key = { it.id }) { note ->
                CommentCard(note, timeZone)
            }
        }
    }
}

@Composable
fun CommentCard(note: Note, timeZone: TimeZone = TimeZone.getDefault()) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = "@${note.author?.username ?: ""} · ${formatBuildTimestamp(note.created_at, timeZone).orEmpty()}",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(note.body ?: "", fontSize = 14.sp)
        }
    }
}
