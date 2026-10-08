package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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

/**
 * Issue Tab：展示分配给我和我创建的 Issue（Open / Closed）。
 */
@Composable
fun IssuesScreen(navController: NavController, authViewModel: AuthViewModel) {
    val mainViewModel: MainViewModel = viewModel()
    val assignedOpenIssues by mainViewModel.assignedOpenIssues.collectAsState()
    val assignedClosedIssues by mainViewModel.assignedClosedIssues.collectAsState()
    val createdOpenIssues by mainViewModel.createdOpenIssues.collectAsState()
    val createdClosedIssues by mainViewModel.createdClosedIssues.collectAsState()
    var includeAssigned by remember { mutableStateOf(false) }
    var includeCreated by remember { mutableStateOf(false) }
    var includeOpen by remember { mutableStateOf(false) }
    var includeClosed by remember { mutableStateOf(false) }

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
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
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

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (issues.isEmpty()) {
                item {
                    Text(
                        text = "没有符合筛选条件的 Issue",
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
