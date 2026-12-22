package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.navigation.NavController
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import top.maimaioo.cnbapp.android.data.model.Build
import top.maimaioo.cnbapp.android.repository.BuildLoadFailure
import top.maimaioo.cnbapp.android.ui.format.formatBuildDuration
import top.maimaioo.cnbapp.android.ui.format.formatBuildTimestamp
import top.maimaioo.cnbapp.android.ui.format.rememberDeviceTimeZone
import top.maimaioo.cnbapp.android.ui.navigation.Routes
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.MainViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.buildLoadFailureReason
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.maimaioo.cnbapp.android.ui.components.CnbIconAction
import top.maimaioo.cnbapp.android.ui.components.CnbSolidCard
import top.maimaioo.cnbapp.android.ui.components.cnbTintSurface
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border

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
    val deviceTimeZone = rememberDeviceTimeZone()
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

    LaunchedEffect(failures.isEmpty()) {
        if (failures.isEmpty()) showFailures = false
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 6.dp, end = 16.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "最近构建",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        updatedAt?.let {
                            Text(
                                text = "数据更新于 ${formatBuildUpdateTime(it)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CnbIconAction(Icons.Filled.Refresh, "刷新构建", onClick = { mainViewModel.refreshBuilds() },
                            enabled = !loading, size = 34.dp)
                        CnbIconAction(Icons.Filled.DeleteSweep, "清理构建缓存", onClick = {
                            mainViewModel.clearBuildCache()
                            coroutineScope.launch {
                                snackbarHostState.showSnackbar("缓存已清理，正在重新加载")
                            }
                        }, size = 34.dp)
                    }
                }
            }
            error?.let { message ->
                item {
                    BuildLoadingErrorCard(
                        message = message,
                        failedCount = failures.size,
                        retryEnabled = !loading,
                        onShowFailures = { showFailures = true },
                        onRetry = { mainViewModel.refreshBuilds(retryFailedOnly = true) },
                    )
                }
            }
            if (!loading && error == null && builds.isEmpty()) {
                item {
                    Text("暂无构建记录", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(builds, key = { buildKey(it) }) { build ->
                BuildCard(build, timeZone = deviceTimeZone) {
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

    if (showFailures && failures.isNotEmpty()) {
        BuildFailuresDialog(
            failures = failures,
            onDismiss = { showFailures = false },
        )
    }
}

@Composable
internal fun BuildLoadingErrorCard(
    message: String,
    failedCount: Int,
    retryEnabled: Boolean,
    onShowFailures: () -> Unit,
    onRetry: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f), RoundedCornerShape(16.dp)),
        cornerRadius = 16.dp,
        colors = CardDefaults.defaultColors(color = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = message,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (failedCount > 0) {
                    TextButton(onClick = onShowFailures) {
                        Text("查看失败仓库 ($failedCount)")
                    }
                }
                TextButton(onClick = onRetry, enabled = retryEnabled) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (failedCount == 0) "重试" else "重试失败仓库")
                }
            }
        }
    }
}

@Composable
internal fun BuildFailuresDialog(
    failures: List<BuildLoadFailure>,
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
                        Text("构建记录加载失败", style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = "${failures.size} 个仓库",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.Close, contentDescription = "关闭失败仓库详情")
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                LazyColumn(
                    modifier = Modifier.weight(1f).testTag("buildFailureList"),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    itemsIndexed(failures, key = { _, failure -> failure.repoPath }) { index, failure ->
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
                                text = buildLoadFailureReason(failure),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (index < failures.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 20.dp),
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End).padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Text("关闭")
                }
            }
        }
    }
}

@Composable
fun BuildCard(
    build: Build,
    timeZone: java.util.TimeZone = java.util.TimeZone.getDefault(),
    onClick: () -> Unit = {},
) {
    CnbSolidCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        onClick = onClick,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier.size(24.dp).clip(CircleShape).background(cnbTintSurface(0.07f)),
                    contentAlignment = Alignment.Center,
                ) { BuildStatusDot(build.status) }
                Text(
                    text = build.displayTitle,
                    modifier = Modifier.weight(1f),
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                )
                Icon(
                    Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = "查看构建详情",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = listOfNotNull(
                    build.displayRepoPath,
                    build.sn.takeIf(String::isNotBlank),
                    build.displayBranch,
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
            build.displayCommitTitle
                .takeIf { it.isNotBlank() && it != build.displayTitle }
                ?.let { commitTitle ->
                    Text(
                        text = commitTitle,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                    )
                }
            val startedAt = build.displayStartedAt
            val timestamp = startedAt ?: build.displayCreatedAt ?: build.displayFinishedAt
            val timestampLabel = when {
                startedAt != null -> "开始于"
                build.displayCreatedAt != null -> "创建于"
                build.displayFinishedAt != null -> "结束于"
                else -> null
            }
            if (timestamp != null || build.displayDuration > 0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (timestamp != null) {
                        Text(
                            text = "${timestampLabel.orEmpty()} ${formatBuildTimestamp(timestamp, timeZone).orEmpty()}",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                        )
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                    if (build.displayDuration > 0) {
                        Text(
                            text = "耗时 ${formatBuildDuration(build.displayDuration)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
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

private fun buildKey(build: Build): String = listOf(
    build.displayRepoPath,
    build.sn,
).joinToString("/")

private fun formatBuildUpdateTime(timestampMillis: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(timestampMillis))

private const val BUILD_DISCOVERY_REFRESH_INTERVAL_MS = 60_000L
private const val ACTIVE_BUILD_STATUS_REFRESH_INTERVAL_MS = 10_000L
