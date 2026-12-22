package top.maimaioo.cnbapp.android.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.maimaioo.cnbapp.android.ui.format.formatBuildTimestamp
import top.maimaioo.cnbapp.android.ui.viewmodel.PullRequestListItem
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults

/** 个人协作列表和仓库 PR 列表共用状态、作者及更新时间展示。 */
@Composable
fun PullRequestRow(
    item: PullRequestListItem,
    timeZone: java.util.TimeZone,
    showRepository: Boolean = true,
    onClick: () -> Unit,
) {
    val pullRequest = item.pullRequest
    val isOpen = pullRequest.state.equals("open", ignoreCase = true) &&
        !pullRequest.merged && !pullRequest.state.equals("merged", ignoreCase = true)
    val isMerged = pullRequest.merged || pullRequest.state.equals("merged", ignoreCase = true)
    val stateLabel = when {
        isMerged -> "已合并"
        isOpen -> "开启"
        pullRequest.state.equals("closed", ignoreCase = true) -> "已关闭"
        else -> "未知状态"
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.defaultColors(color = MaterialTheme.colorScheme.surface),
        onClick = onClick,
    ) {
        Row(modifier = Modifier.padding(12.dp)) {
            Icon(
                imageVector = Icons.Filled.Circle,
                contentDescription = null,
                modifier = Modifier
                    .padding(top = 4.dp)
                    .size(12.dp),
                tint = when {
                    isOpen -> Color(0xFF00A862)
                    isMerged -> MaterialTheme.colorScheme.tertiary
                    else -> Color.Gray
                },
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(pullRequest.title, fontWeight = FontWeight.Medium)
                Spacer(modifier = Modifier.height(4.dp))
                if (showRepository) Text(
                    text = item.repoPath,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "#${pullRequest.number} · $stateLabel · ${pullRequest.source_branch ?: pullRequest.head?.ref.orEmpty()} → ${pullRequest.target_branch ?: pullRequest.base?.ref.orEmpty()}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val updatedAt = formatBuildTimestamp(pullRequest.updated_at ?: pullRequest.created_at, timeZone)
                val author = pullRequest.author?.username.orEmpty()
                if (!updatedAt.isNullOrBlank() || author.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = listOfNotNull(author.takeIf(String::isNotBlank)?.let { "@$it" }, updatedAt)
                            .joinToString(" · "),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
