package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.Commit
import top.maimaioo.cnbapp.android.network.ChangedFile
import top.maimaioo.cnbapp.android.ui.viewmodel.PullRequestDetailViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.PullRequestDetailViewModelFactory

/**
 * PR 详情页：PR 概览、提交、文件变更。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PullRequestDetailScreen(repoPath: String, number: Int, navController: NavController) {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as CNBApplication
    val viewModel: PullRequestDetailViewModel = viewModel(factory = PullRequestDetailViewModelFactory(app))
    LaunchedEffect(repoPath, number) { viewModel.load(repoPath, number) }

    val pr by viewModel.pr.collectAsState()
    val commits by viewModel.commits.collectAsState()
    val files by viewModel.files.collectAsState()
    val loading by viewModel.loading.collectAsState()

    var selectedTab by remember { mutableStateOf(0) }
    val tabs = listOf("概览", "提交", "文件")

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("PR #$number") },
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

            if (loading && pr == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                return@Column
            }

            when (selectedTab) {
                0 -> PROverview(pr)
                1 -> PRCommits(commits)
                2 -> PRFiles(files)
            }
        }
    }
}

@Composable
private fun PROverview(pr: top.maimaioo.cnbapp.android.data.model.PullRequest?) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        pr?.let { p ->
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(p.title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "${p.source_branch ?: p.head?.ref.orEmpty()} → ${p.target_branch ?: p.base?.ref.orEmpty()}",
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "作者 @${p.author?.username ?: ""} · 状态 ${p.state}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val description = p.description ?: p.body
                        if (!description.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(description, fontSize = 14.sp)
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text("+${p.additions} / -${p.deletions}")
                            Text("${p.changed_files} 文件")
                            Text("${p.commits} 提交")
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
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(commits, key = { it.id }) { commit ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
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
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(files, key = { it.filename }) { file ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(file.filename, fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${file.status} · +${file.additions} / -${file.deletions}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
