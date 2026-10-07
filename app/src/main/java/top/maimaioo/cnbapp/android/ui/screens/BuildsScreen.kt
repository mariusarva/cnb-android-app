package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.navigation.NavController
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import top.maimaioo.cnbapp.android.data.model.Build
import top.maimaioo.cnbapp.android.ui.navigation.Routes
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.MainViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.buildLoadFailureReason

/**
 * 构建 Tab：展示流水线构建记录。
 */
@Composable
fun BuildsScreen(navController: NavController, authViewModel: AuthViewModel) {
    val mainViewModel: MainViewModel = viewModel()
    val builds by mainViewModel.builds.collectAsState()
    val loading by mainViewModel.buildsLoading.collectAsState()
    val error by mainViewModel.buildsError.collectAsState()
    val failures by mainViewModel.buildsFailures.collectAsState()
    val updatedAt by mainViewModel.buildsUpdatedAt.collectAsState()
    var showFailures by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        mainViewModel.refreshBuilds()
        while (isActive) {
            delay(BUILD_DISCOVERY_REFRESH_INTERVAL_MS)
            mainViewModel.refreshBuilds()
        }
    }

    LaunchedEffect(Unit) {
        while (isActive) {
            delay(ACTIVE_BUILD_STATUS_REFRESH_INTERVAL_MS)
            mainViewModel.refreshActiveBuildStatuses()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "最近构建",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        updatedAt?.let {
                            Text(
                                text = "数据更新于 ${formatBuildUpdateTime(it)}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    IconButton(
                        onClick = { mainViewModel.refreshBuilds() },
                        enabled = !loading,
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "刷新构建")
                    }
                    IconButton(
                        onClick = {
                            mainViewModel.clearBuildCache()
                            coroutineScope.launch {
                                snackbarHostState.showSnackbar("缓存已清理，正在重新加载")
                            }
                        },
                    ) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = "清理构建缓存")
                    }
                }
            }
            if (loading) {
                item {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = "正在更新构建记录…",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            error?.let { message ->
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                            Text(message, color = MaterialTheme.colorScheme.onErrorContainer)
                            if (failures.isNotEmpty()) {
                                TextButton(onClick = { showFailures = !showFailures }) {
                                    Text(if (showFailures) "收起失败仓库" else "查看失败仓库")
                                }
                                if (showFailures) {
                                    failures.forEach { failure ->
                                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                            Text(
                                                text = failure.repoPath,
                                                color = MaterialTheme.colorScheme.onErrorContainer,
                                                fontWeight = FontWeight.Medium,
                                            )
                                            Text(
                                                text = buildLoadFailureReason(failure),
                                                color = MaterialTheme.colorScheme.onErrorContainer,
                                                fontSize = 12.sp,
                                            )
                                        }
                                    }
                                }
                            }
                            TextButton(
                                onClick = { mainViewModel.refreshBuilds(retryFailedOnly = true) },
                                enabled = !loading,
                            ) {
                                Text(if (failures.isEmpty()) "重试" else "重试失败仓库")
                            }
                        }
                    }
                }
            }
            if (!loading && error == null && builds.isEmpty()) {
                item {
                    Text("暂无构建记录", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(builds, key = { buildKey(it) }) { build ->
                BuildCard(build) {
                    val repoPath = build.displayRepoPath
                    if (!repoPath.isNullOrBlank() && build.sn.isNotBlank()) {
                        navController.navigate(Routes.buildDetail(repoPath, build.sn))
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
fun BuildCard(build: Build, onClick: () -> Unit = {}) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BuildStatusDot(build.status)
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = build.displayTitle,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = listOfNotNull(
                        build.displayRepoPath,
                        build.sn.takeIf(String::isNotBlank),
                        build.displayBranch,
                    ).joinToString(" · "),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (build.displayCommitTitle.isNotBlank()) {
                    Text(
                        text = build.displayCommitTitle,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                build.displayTime?.let { time ->
                    Text(
                        text = "开始于 $time",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (build.displayDuration > 0) {
                    Text(
                        text = "耗时 ${formatBuildDuration(build.displayDuration)}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Icon(
                Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = "查看构建详情",
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
fun BuildStatusDot(status: String?) {
    val color = when (status?.lowercase()) {
        "success", "passed", "ok" -> Color(0xFF00A862)
        "failed", "error" -> Color(0xFFE53935)
        "running", "pending", "in_progress" -> Color(0xFFFB8C00)
        else -> Color.Gray
    }
    Box(
        modifier = Modifier
            .size(12.dp)
            .background(color, CircleShape)
    )
}

private fun formatBuildDuration(durationMillis: Long): String {
    val seconds = durationMillis / 1_000L
    return if (seconds < 60) {
        "${seconds}s"
    } else {
        "${seconds / 60}m ${seconds % 60}s"
    }
}

private fun buildKey(build: Build): String = listOf(
    build.displayRepoPath,
    build.sn,
).joinToString("/")

private fun formatBuildUpdateTime(timestampMillis: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(timestampMillis))

private const val BUILD_DISCOVERY_REFRESH_INTERVAL_MS = 60_000L
private const val ACTIVE_BUILD_STATUS_REFRESH_INTERVAL_MS = 10_000L
