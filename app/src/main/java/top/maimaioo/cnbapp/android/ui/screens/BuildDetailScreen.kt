package top.maimaioo.cnbapp.android.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.Build
import top.maimaioo.cnbapp.android.ui.components.CnbBadge
import top.maimaioo.cnbapp.android.ui.components.CnbIconAction
import top.maimaioo.cnbapp.android.ui.components.CnbSolidCard
import top.maimaioo.cnbapp.android.ui.components.cnbTintSurface
import top.maimaioo.cnbapp.android.ui.format.formatBuildDuration
import top.maimaioo.cnbapp.android.ui.format.formatBuildTimestamp
import top.maimaioo.cnbapp.android.ui.format.BuildLogSeverity
import top.maimaioo.cnbapp.android.ui.format.classifyBuildLogLine
import top.maimaioo.cnbapp.android.ui.format.rememberDeviceTimeZone
import top.maimaioo.cnbapp.android.ui.format.stripBuildLogAnsi
import top.maimaioo.cnbapp.android.ui.viewmodel.BuildDetailViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.BuildDetailViewModelFactory
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar

@Composable
fun BuildDetailScreen(repoPath: String, sn: String, navController: NavController) {
    val viewModel: BuildDetailViewModel = viewModel(
        factory = BuildDetailViewModelFactory(currentApplication()),
    )
    LaunchedEffect(repoPath, sn) { viewModel.load(repoPath, sn) }

    val build by viewModel.build.collectAsState()
    val loading by viewModel.loading.collectAsState()
    val error by viewModel.error.collectAsState()
    val stageLogs by viewModel.stageLogs.collectAsState()
    val stageLogLoading by viewModel.stageLogLoading.collectAsState()
    val stageLogErrors by viewModel.stageLogErrors.collectAsState()
    val context = LocalContext.current
    val deviceTimeZone = rememberDeviceTimeZone()

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "构建详情",
                actions = {
                    Row(
                        modifier = Modifier.padding(end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CnbIconAction(
                            icon = Icons.Filled.Refresh,
                            contentDescription = "刷新构建详情",
                            onClick = { viewModel.load(repoPath, sn, forceRefresh = true) },
                            enabled = !loading,
                            size = 36.dp,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        if (loading && build == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 112.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    if (!error.isNullOrBlank()) {
                        Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                    }
                    BuildDetailContent(
                        build = build,
                        repoPath = repoPath,
                        sn = sn,
                        stageLogs = stageLogs,
                        stageLogLoading = stageLogLoading,
                        stageLogErrors = stageLogErrors,
                        timeZone = deviceTimeZone,
                        onLoadStageLog = viewModel::loadStageLog,
                    ) { url ->
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }
                }
            }
        }
    }
}

@Composable
internal fun BuildDetailContent(
    build: Build?,
    repoPath: String,
    sn: String,
    stageLogs: Map<String, top.maimaioo.cnbapp.android.data.model.BuildStageLog>,
    stageLogLoading: Set<String>,
    stageLogErrors: Map<String, String>,
    timeZone: java.util.TimeZone = java.util.TimeZone.getDefault(),
    onLoadStageLog: (String, String, String, String?) -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val actual = build ?: Build(sn = sn, repo_path = repoPath)
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        BuildDetailSummaryCard(actual, repoPath, sn)

        CnbSolidCard(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = 18.dp,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
            ) {
                Text(
                    "构建信息",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(vertical = 10.dp),
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                actual.displayPipelineName.takeIf(String::isNotBlank)?.let { BuildDetailRow("流水线", it) }
                actual.displayBranch?.let { BuildDetailRow("分支", it) }
                actual.displayCommitTitle.takeIf(String::isNotBlank)?.let { BuildDetailRow("提交", it) }
                actual.displayCreatedAt?.let { BuildDetailRow("创建时间", formatBuildTimestamp(it, timeZone).orEmpty()) }
                actual.displayStartedAt?.let { BuildDetailRow("开始时间", formatBuildTimestamp(it, timeZone).orEmpty()) }
                actual.displayFinishedAt?.let { BuildDetailRow("结束时间", formatBuildTimestamp(it, timeZone).orEmpty()) }
                actual.displayDuration.takeIf { it > 0 }?.let {
                    BuildDetailRow("耗时", formatBuildDuration(it))
                }
                val triggerUser = actual.creator?.nickname?.ifBlank { actual.creator.username }
                    ?.takeIf(String::isNotBlank)
                    ?: actual.nickname?.takeIf(String::isNotBlank)
                triggerUser?.let { BuildDetailRow("触发用户", it) }
            }
        }

        val pipelineStatuses = actual.pipeline_statuses.values
        if (pipelineStatuses.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("子流水线", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                actual.pipeline_statuses.entries
                    .sortedBy { it.value.name }
                    .forEach { (pipelineKey, pipeline) ->
                        val pipelineId = pipeline.id.ifBlank { pipelineKey }
                        BuildPipelineStatusContent(
                            pipelineId = pipelineId,
                            pipeline = pipeline,
                            stageLogs = stageLogs,
                            stageLogLoading = stageLogLoading,
                            stageLogErrors = stageLogErrors,
                            onLoadStageLog = { stageId, status ->
                                onLoadStageLog(repoPath, pipelineId, stageId, status)
                            },
                        )
                    }
            }
        } else if (actual.pipelines.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("子流水线", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                CnbSolidCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 18.dp,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                    ) {
                        actual.pipelines.forEach { pipeline ->
                            BuildDetailRow(
                                pipeline.id.ifBlank { "流水线" },
                                listOfNotNull(
                                    pipeline.status,
                                    pipeline.create_time?.let { formatBuildTimestamp(it, timeZone) },
                                ).joinToString(" · ").ifBlank { "未知" },
                            )
                        }
                    }
                }
            }
        }

        actual.displayUrl?.takeIf(String::isNotBlank)?.let { url ->
            Button(onClick = { onOpenUrl(url) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.size(8.dp))
                Text("打开构建日志")
            }
        }
    }
}

@Composable
private fun BuildDetailSummaryCard(build: Build, repoPath: String, sn: String) {
    CnbSolidCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 18.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .background(buildStatusColor(build.status), CircleShape),
                )
                Spacer(modifier = Modifier.size(8.dp))
                CnbBadge(
                    text = build.status.ifBlank { "未知状态" },
                    containerColor = cnbTintSurface(0.10f),
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    "构建 ${build.sn.ifBlank { sn }}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = build.displayTitle,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = build.displayRepoPath ?: repoPath,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BuildPipelineStatusContent(
    pipelineId: String,
    pipeline: top.maimaioo.cnbapp.android.data.model.BuildPipelineStatus,
    stageLogs: Map<String, top.maimaioo.cnbapp.android.data.model.BuildStageLog>,
    stageLogLoading: Set<String>,
    stageLogErrors: Map<String, String>,
    onLoadStageLog: (String, String?) -> Unit,
) {
    val pipelineColor = buildStatusColor(pipeline.status)
    CnbSolidCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 18.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(pipelineColor, CircleShape),
                )
                Text(
                    pipeline.name.ifBlank { pipeline.id.ifBlank { "未命名" } },
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                CnbBadge(
                    text = pipeline.status.ifBlank { "未知状态" },
                    containerColor = pipelineColor.copy(alpha = 0.12f),
                    contentColor = pipelineColor,
                )
                Spacer(Modifier.weight(1f))
                pipeline.duration.takeIf { it > 0 }?.let {
                    Text(
                        formatBuildDuration(it),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            pipeline.stages.forEachIndexed { index, stage ->
                val key = "$pipelineId/${stage.id}"
                var expanded by remember(key) { mutableStateOf(false) }
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                expanded = !expanded
                                if (expanded) onLoadStageLog(stage.id, stage.status.takeIf(String::isNotBlank))
                            }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .background(buildStatusColor(stage.status), CircleShape),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                stage.name.ifBlank { stage.id },
                                fontWeight = FontWeight.Medium,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                listOfNotNull(
                                    stage.status.takeIf(String::isNotBlank),
                                    stage.duration.takeIf { it > 0 }?.let(::formatBuildDuration),
                                ).joinToString(" · ").ifBlank { "未知" },
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        Text(
                            if (expanded) "收起" else "日志",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (expanded) {
                        when {
                            key in stageLogLoading -> CircularProgressIndicator(
                                modifier = Modifier.padding(8.dp).size(20.dp),
                                strokeWidth = 2.dp,
                            )
                            stageLogErrors[key] != null -> BuildLogNotice(
                                text = stageLogErrors[key].orEmpty(),
                                isError = true,
                            )
                            stageLogs[key] != null -> {
                                val log = stageLogs.getValue(key)
                                val hasLogContent = remember(log.content) {
                                    log.content.any { stripBuildLogAnsi(it).isNotBlank() }
                                }
                                if (!hasLogContent) {
                                    BuildLogNotice(
                                        text = log.error.ifBlank { "该阶段没有日志输出" },
                                        isError = false,
                                    )
                                } else {
                                    BuildStageLogViewer(log.content, key)
                                }
                            }
                        }
                    }
                }
                if (index < pipeline.stages.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 14.dp),
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun BuildStageLogViewer(lines: List<String>, logKey: String) {
    val colors = MaterialTheme.colorScheme
    val isDark = isSystemInDarkTheme()
    val lineNumberWidth = maxOf(36, lines.size.toString().length.coerceAtLeast(3) * 8 + 12).dp

    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        shape = RoundedCornerShape(14.dp),
        color = colors.surfaceVariant,
        border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("日志输出", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    "${lines.size} 行",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
            HorizontalDivider(color = colors.outlineVariant)
            SelectionContainer {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                    contentPadding = PaddingValues(vertical = 6.dp),
                ) {
                    itemsIndexed(lines, key = { index, _ -> "$logKey/$index" }) { index, rawLine ->
                        val line = remember(rawLine) { stripBuildLogAnsi(rawLine) }
                        val severity = remember(rawLine) { classifyBuildLogLine(rawLine) }
                        val accent = when (severity) {
                            BuildLogSeverity.ERROR -> colors.error
                            BuildLogSeverity.WARNING -> if (isDark) Color(0xFFFFB74D) else Color(0xFF9A5700)
                            BuildLogSeverity.SUCCESS -> if (isDark) Color(0xFF81C784) else Color(0xFF2E7D32)
                            BuildLogSeverity.NORMAL -> colors.outlineVariant
                        }
                        val lineBackground = when (severity) {
                            BuildLogSeverity.ERROR -> colors.errorContainer.copy(alpha = 0.24f)
                            BuildLogSeverity.WARNING -> colors.tertiaryContainer.copy(alpha = 0.24f)
                            BuildLogSeverity.SUCCESS -> colors.primaryContainer.copy(alpha = 0.18f)
                            BuildLogSeverity.NORMAL -> Color.Transparent
                        }
                        val lineColor = when (severity) {
                            BuildLogSeverity.ERROR -> colors.error
                            BuildLogSeverity.WARNING -> accent
                            BuildLogSeverity.SUCCESS -> accent
                            BuildLogSeverity.NORMAL -> colors.onSurface
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                                .background(lineBackground, RoundedCornerShape(4.dp))
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = (index + 1).toString().padStart(3, '0'),
                                modifier = Modifier.width(lineNumberWidth).padding(top = 1.dp),
                                color = colors.outline,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 18.sp,
                                ),
                            )
                            Box(
                                modifier = Modifier
                                    .padding(top = 3.dp, end = 8.dp)
                                    .width(3.dp)
                                    .height(12.dp)
                                    .background(accent, RoundedCornerShape(2.dp)),
                            )
                            Text(
                                text = line.ifEmpty { " " },
                                modifier = Modifier.weight(1f),
                                color = lineColor,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 18.sp,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BuildLogNotice(text: String, isError: Boolean) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        shape = RoundedCornerShape(12.dp),
        color = if (isError) colors.errorContainer else colors.surfaceVariant,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodySmall,
            color = if (isError) colors.onErrorContainer else colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun BuildDetailRow(label: String, value: String) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                label,
                modifier = Modifier.width(68.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
            )
            Text(
                value,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun buildStatusColor(status: String): Color {
    val normalized = status.lowercase()
    return when {
        normalized.contains("fail") || normalized.contains("error") -> MaterialTheme.colorScheme.error
        normalized.contains("success") -> if (isSystemInDarkTheme()) Color(0xFF81C784) else Color(0xFF2E7D32)
        normalized.contains("pending") || normalized.contains("start") ||
            normalized.contains("prepare") || normalized.contains("running") -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
}

@Composable
private fun currentApplication(): CNBApplication =
    androidx.compose.ui.platform.LocalContext.current.applicationContext as CNBApplication
