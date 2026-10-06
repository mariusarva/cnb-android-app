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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
private fun BuildDetailContent(
    build: Build?,
    repoPath: String,
    sn: String,
    stageLogs: Map<String, top.maimaioo.cnbapp.android.data.model.BuildStageLog>,
    stageLogLoading: Set<String>,
    stageLogErrors: Map<String, String>,
    onLoadStageLog: (String, String, String, String?) -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val actual = build ?: Build(sn = sn, repo_path = repoPath)
    Text(actual.displayTitle, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
    Spacer(modifier = Modifier.height(4.dp))
    BuildStatusDot(actual.status)
    Spacer(modifier = Modifier.height(12.dp))
    BuildDetailRow("仓库", actual.displayRepoPath ?: repoPath)
    BuildDetailRow("构建编号", actual.sn.ifBlank { sn })
    BuildDetailRow("状态", actual.status.ifBlank { "未知" })
    BuildDetailRow("流水线", actual.displayPipelineName)
    actual.displayBranch?.let { BuildDetailRow("分支", it) }
    actual.displayCommitTitle.takeIf(String::isNotBlank)?.let { BuildDetailRow("提交", it) }
    actual.displayTime?.let { BuildDetailRow("创建时间", it) }
    actual.started_at?.let { BuildDetailRow("开始时间", it) }
    actual.finished_at?.let { BuildDetailRow("结束时间", it) }
    actual.displayDuration.takeIf { it > 0 }?.let {
        BuildDetailRow("耗时", formatBuildDuration(it))
    }
    val triggerUser = actual.creator?.nickname?.ifBlank { actual.creator.username }
        ?.takeIf(String::isNotBlank)
        ?: actual.nickname?.takeIf(String::isNotBlank)
    triggerUser?.let { BuildDetailRow("触发用户", it) }
    val pipelineStatuses = actual.pipeline_statuses.values
    if (pipelineStatuses.isNotEmpty()) {
        Spacer(modifier = Modifier.height(8.dp))
        Text("子流水线", fontWeight = FontWeight.SemiBold)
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
    } else if (actual.pipelines.isNotEmpty()) {
        Spacer(modifier = Modifier.height(8.dp))
        Text("子流水线", fontWeight = FontWeight.SemiBold)
        actual.pipelines.forEach { pipeline ->
            BuildDetailRow(
                pipeline.id.ifBlank { "流水线" },
                listOfNotNull(pipeline.status, pipeline.create_time).joinToString(" · ").ifBlank { "未知" },
            )
        }
    }
    actual.displayUrl?.takeIf(String::isNotBlank)?.let { url ->
        Spacer(modifier = Modifier.height(8.dp))
        Button(onClick = { onOpenUrl(url) }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.size(8.dp))
            Text("打开构建日志")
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
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        BuildDetailRow("名称", pipeline.name.ifBlank { pipeline.id.ifBlank { "未命名" } })
        BuildDetailRow("状态", pipeline.status.ifBlank { "未知" })
        pipeline.duration.takeIf { it > 0 }?.let {
            BuildDetailRow("耗时", formatBuildDuration(it))
        }
        pipeline.stages.forEach { stage ->
            val key = "$pipelineId/${stage.id}"
            var expanded by remember(key) { mutableStateOf(false) }
            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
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
        }
    }
}

@Composable
private fun BuildDetailRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, modifier = Modifier.weight(0.28f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, modifier = Modifier.weight(0.72f))
    }
}

private fun formatBuildDuration(durationMillis: Long): String {
    val seconds = durationMillis / 1_000L
    return if (seconds < 60) "${seconds}s" else "${seconds / 60}m ${seconds % 60}s"
}

@Composable
private fun currentApplication(): CNBApplication =
    androidx.compose.ui.platform.LocalContext.current.applicationContext as CNBApplication
