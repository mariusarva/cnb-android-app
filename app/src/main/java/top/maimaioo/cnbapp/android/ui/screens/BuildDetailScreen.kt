package top.maimaioo.cnbapp.android.ui.screens

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.Build
import top.maimaioo.cnbapp.android.ui.format.formatBuildDuration
import top.maimaioo.cnbapp.android.ui.format.formatBuildTimestamp
import top.maimaioo.cnbapp.android.ui.format.rememberDeviceTimeZone
import top.maimaioo.cnbapp.android.ui.viewmodel.BuildDetailViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.BuildDetailViewModelFactory

@OptIn(ExperimentalMaterial3Api::class)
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
            TopAppBar(
                title = { Text("构建详情") },
                actions = {
                    TextButton(onClick = { viewModel.load(repoPath, sn, forceRefresh = true) }, enabled = !loading) {
                        Text("刷新")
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
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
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

        Column {
            Text("构建信息", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
            HorizontalDivider(modifier = Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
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

        val pipelineStatuses = actual.pipeline_statuses.values
        if (pipelineStatuses.isNotEmpty()) {
            Column {
                Text("子流水线", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                HorizontalDivider(modifier = Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                actual.pipeline_statuses.entries
                    .sortedBy { it.value.name }
                    .forEachIndexed { index, (pipelineKey, pipeline) ->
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
                        if (index < actual.pipeline_statuses.size - 1) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
            }
        } else if (actual.pipelines.isNotEmpty()) {
            Column {
                Text("子流水线", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                HorizontalDivider(modifier = Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                actual.pipelines.forEachIndexed { index, pipeline ->
                    BuildDetailRow(
                        pipeline.id.ifBlank { "流水线" },
                        listOfNotNull(
                            pipeline.status,
                            pipeline.create_time?.let { formatBuildTimestamp(it, timeZone) },
                        ).joinToString(" · ").ifBlank { "未知" },
                    )
                    if (index < actual.pipelines.lastIndex) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BuildStatusDot(build.status)
                Spacer(modifier = Modifier.size(8.dp))
                Text(
                    build.status.ifBlank { "未知状态" },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
    Column(modifier = Modifier.padding(vertical = 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    pipeline.name.ifBlank { pipeline.id.ifBlank { "未命名" } },
                    fontWeight = FontWeight.Medium,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    pipeline.status.ifBlank { "未知状态" },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            pipeline.duration.takeIf { it > 0 }?.let {
                Text(
                    formatBuildDuration(it),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        pipeline.stages.forEachIndexed { index, stage ->
            val key = "$pipelineId/${stage.id}"
            var expanded by remember(key) { mutableStateOf(false) }
            Column(modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 4.dp, bottom = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stage.name.ifBlank { stage.id }, fontWeight = FontWeight.Medium)
                        Text(
                            listOfNotNull(
                                stage.status.takeIf(String::isNotBlank),
                                stage.duration.takeIf { it > 0 }?.let(::formatBuildDuration),
                            ).joinToString(" · ").ifBlank { "未知" },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    TextButton(onClick = {
                        expanded = !expanded
                        if (expanded) onLoadStageLog(stage.id, stage.status.takeIf(String::isNotBlank))
                    }) { Text(if (expanded) "收起日志" else "查看日志") }
                }
                if (expanded) {
                    when {
                        key in stageLogLoading -> CircularProgressIndicator(
                            modifier = Modifier.padding(8.dp).size(20.dp),
                            strokeWidth = 2.dp,
                        )
                        stageLogErrors[key] != null -> Text(
                            stageLogErrors[key].orEmpty(),
                            color = MaterialTheme.colorScheme.error,
                        )
                        stageLogs[key] != null -> {
                            val log = stageLogs.getValue(key)
                            val hasLogContent = remember(log.content) {
                                log.content.any(String::isNotBlank)
                            }
                            if (!hasLogContent) {
                                Text(
                                    text = log.error.ifBlank { "该阶段没有日志输出" },
                                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                                ) {
                                    itemsIndexed(
                                        items = log.content,
                                        key = { index, _ -> "$key/$index" },
                                    ) { _, line ->
                                        Text(
                                            text = line,
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (index < pipeline.stages.lastIndex) {
                HorizontalDivider(
                    modifier = Modifier.padding(start = 12.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }
        }
    }
}

@Composable
private fun BuildDetailRow(label: String, value: String) {
    Column {
        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
            Text(
                label,
                modifier = Modifier.weight(0.32f),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(value, modifier = Modifier.weight(0.68f), style = MaterialTheme.typography.bodyMedium)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun currentApplication(): CNBApplication =
    androidx.compose.ui.platform.LocalContext.current.applicationContext as CNBApplication
