package top.maimaioo.cnbapp.android.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.maimaioo.cnbapp.android.data.model.Repo
import top.maimaioo.cnbapp.android.ui.format.formatBuildTimestamp
import top.maimaioo.cnbapp.android.ui.format.rememberDeviceTimeZone
import top.maimaioo.cnbapp.android.ui.format.visibilityLabel
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults

/** 首页、全部仓库与组织仓库共用卡片，统一完整路径及可见性展示。 */
@Composable
fun RepoCard(repo: Repo, isPinned: Boolean? = null, pinEnabled: Boolean = true,
    onPinChange: (Boolean) -> Unit = {}, onClick: () -> Unit = {}) {
    val timeZone = rememberDeviceTimeZone()
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.defaultColors(color = MaterialTheme.colorScheme.surface), onClick = onClick) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(repo.path, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (isPinned != null) RepositoryPinButton(repo, isPinned, pinEnabled, onPinChange)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repo.visibilityLabel()?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
                if (repo.archived) Text("已归档", style = MaterialTheme.typography.labelMedium)
            }
            repo.description?.takeIf(String::isNotBlank)?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("★ ${repo.star_count}", style = MaterialTheme.typography.labelMedium)
                Text("⑂ ${repo.fork_count}", style = MaterialTheme.typography.labelMedium)
                repo.language?.takeIf(String::isNotBlank)?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                }
            }
            formatBuildTimestamp(repo.displayUpdatedAt, timeZone)?.let {
                Text("更新于 $it", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
