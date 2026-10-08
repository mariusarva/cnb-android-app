package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.data.model.Issue
import top.maimaioo.cnbapp.android.data.model.listIdentity
import top.maimaioo.cnbapp.android.ui.navigation.Routes
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.MainViewModel

/**
 * Issue Tab：展示分配给我和我创建的 Issue（Open / Closed）。
 */
@Composable
fun IssuesScreen(navController: NavController, authViewModel: AuthViewModel) {
    val mainViewModel: MainViewModel = viewModel()
    val openIssues by mainViewModel.openIssues.collectAsState()
    val closedIssues by mainViewModel.closedIssues.collectAsState()
    var showOpen by remember { mutableStateOf(true) }

    val issues = if (showOpen) openIssues else closedIssues

    Column(modifier = Modifier.fillMaxSize()) {
        // Tab 切换
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            FilterChip(
                selected = showOpen,
                onClick = { showOpen = true },
                label = { Text("开启 (${openIssues.size})") }
            )
            FilterChip(
                selected = !showOpen,
                onClick = { showOpen = false },
                label = { Text("已关闭 (${closedIssues.size})") }
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (issues.isEmpty()) {
                item {
                    Text(
                        text = "暂无 Issue",
                        modifier = Modifier.padding(top = 32.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
fun IssueRow(issue: Issue, showRepository: Boolean = true, onClick: () -> Unit = {}) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(modifier = Modifier.padding(12.dp)) {
            Icon(
                imageVector = Icons.Filled.Circle,
                contentDescription = null,
                modifier = Modifier
                    .padding(top = 4.dp)
                    .size(12.dp),
                tint = if (issue.state == "open") Color(0xFF00A862) else Color.Gray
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
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                }
                Text(
                    text = "#${issue.number} · ${issue.state} · ${issue.comments} 评论",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
