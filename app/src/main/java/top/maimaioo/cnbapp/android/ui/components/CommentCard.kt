package top.maimaioo.cnbapp.android.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.TimeZone
import top.maimaioo.cnbapp.android.data.model.CommentStatusGroup
import top.maimaioo.cnbapp.android.data.model.Note
import top.maimaioo.cnbapp.android.data.model.NpcRepositoryEntry
import top.maimaioo.cnbapp.android.data.model.npcStatuses
import top.maimaioo.cnbapp.android.ui.format.formatBuildTimestamp
import top.maimaioo.cnbapp.android.utils.CnbBuildTarget
import top.maimaioo.cnbapp.android.utils.parseCnbBuildTarget
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults

/** Issue 与 PR 共用评论卡片；NPC 状态完全来自该评论的 statuses.npc。 */
@Composable
fun CommentCard(
    note: Note,
    timeZone: TimeZone = TimeZone.getDefault(),
    npcEntries: List<NpcRepositoryEntry> = emptyList(),
    repoPath: String? = null,
    onOpenBuild: ((CnbBuildTarget) -> Unit)? = null,
) {
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.defaultColors(color = MaterialTheme.colorScheme.surface)) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = "@${note.author?.username.orEmpty()} · ${formatBuildTimestamp(note.created_at, timeZone).orEmpty()}",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            MarkdownContent(note.body.orEmpty(), repoPath = repoPath)
            note.npcStatuses.forEach { group ->
                Spacer(Modifier.height(8.dp))
                NpcCommentStatus(group, npcEntries, onOpenBuild)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NpcCommentStatus(
    group: CommentStatusGroup,
    entries: List<NpcRepositoryEntry>,
    onOpenBuild: ((CnbBuildTarget) -> Unit)?,
) {
    val slug = group.slug.ifBlank {
        if (group.name.equals("CodeBuddy", ignoreCase = true)) "npc/CodeBuddy" else ""
    }
    val entry = entries.find { it.path.equals(slug, ignoreCase = true) }
    val role = entry?.roles?.find { it.name == group.name }
        ?: entry?.roles?.find { it.name == entry.defaultRole && group.name.equals("CodeBuddy", ignoreCase = true) }
    val name = role?.slogan?.takeIf(String::isNotBlank) ?: group.name.ifBlank { slug.ifBlank { "NPC" } }
    var showDetails by remember(group.key) { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClickLabel = "查看 NPC 状态") { showDetails = true },
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CnbAvatar(
                    avatarUrl = role?.avatarUrl ?: entry?.avatarUrl,
                    identityPath = slug.takeIf(String::isNotBlank),
                    displayName = name,
                    modifier = Modifier.size(24.dp),
                    useLogoFallback = false,
                    throttleNetworkRequests = true,
                )
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                Text("NPC", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (group.statuses.isEmpty()) {
                    Text("暂无状态", style = MaterialTheme.typography.labelMedium)
                } else {
                    group.statuses.groupingBy { it.state }.eachCount().forEach { (state, count) ->
                        NpcStateLabel(state, count)
                    }
                }
            }
        }
    }
    if (showDetails) {
        val detailBody: @Composable () -> Unit = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (group.statuses.isEmpty()) Text("服务端尚未返回执行状态")
                group.statuses.forEach { status ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        NpcStateLabel(status.state)
                        if (status.context.isNotBlank()) Text(status.context, fontWeight = FontWeight.Medium)
                        if (status.description.isNotBlank()) Text(status.description)
                        parseCnbBuildTarget(status.targetUrl)?.let { target ->
                            TextButton(
                                enabled = onOpenBuild != null,
                                onClick = {
                                    showDetails = false
                                    onOpenBuild?.invoke(target)
                                },
                            ) { Text("查看构建") }
                        }
                    }
                }
            }
        }
        val glassBackdrop = LocalMiuixBackdrop.current
        if (isGlassSupported && glassBackdrop != null) {
            CnbGlassDialog(
                backdrop = glassBackdrop,
                onDismissRequest = { showDetails = false },
                title = name,
            ) {
                detailBody()
                TextButton(onClick = { showDetails = false }) { Text("关闭") }
            }
        } else {
            AlertDialog(
                onDismissRequest = { showDetails = false },
                title = { Text(name) },
                text = { detailBody() },
                confirmButton = { TextButton(onClick = { showDetails = false }) { Text("关闭") } },
            )
        }
    }
}

@Composable
private fun NpcStateLabel(state: String, count: Int? = null) {
    val label: String
    val icon: ImageVector
    val color: Color
    when (state) {
        "pending" -> { label = "进行中"; icon = Icons.Default.HourglassEmpty
            color = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFFFFB74D) else Color(0xFFB56A00) }
        "success" -> { label = "成功"; icon = Icons.Default.CheckCircle
            color = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFF81C784) else Color(0xFF248343) }
        "failure" -> { label = "失败"; icon = Icons.Default.ErrorOutline; color = MaterialTheme.colorScheme.error }
        "error" -> { label = "错误"; icon = Icons.Default.ErrorOutline; color = MaterialTheme.colorScheme.error }
        "skipped" -> { label = "已跳过"; icon = Icons.Default.SkipNext; color = MaterialTheme.colorScheme.onSurfaceVariant }
        else -> { label = "未知状态"; icon = Icons.AutoMirrored.Filled.HelpOutline; color = MaterialTheme.colorScheme.onSurfaceVariant }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp), tint = color)
        Text(if (count == null) label else "$label $count", color = color, style = MaterialTheme.typography.labelMedium)
    }
}
