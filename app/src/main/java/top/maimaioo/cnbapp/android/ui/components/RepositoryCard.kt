package top.maimaioo.cnbapp.android.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.maimaioo.cnbapp.android.data.model.Repo
import top.maimaioo.cnbapp.android.ui.format.formatBuildTimestamp
import top.maimaioo.cnbapp.android.ui.format.rememberDeviceTimeZone
import top.maimaioo.cnbapp.android.ui.format.visibilityLabel

/** 首页、全部仓库与组织仓库共用卡片，统一完整路径及可见性展示。 */
@Composable
fun RepoCard(repo: Repo, isPinned: Boolean? = null, pinEnabled: Boolean = true,
    onPinChange: (Boolean) -> Unit = {}, onClick: () -> Unit = {}) {
    val timeZone = rememberDeviceTimeZone()
    CnbSolidCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 20.dp, onClick = onClick) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CnbIconTile(Icons.Filled.Folder, size = 38.dp)
                Text(repo.path, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall)
                if (isPinned != null) RepositoryPinButton(repo, isPinned, pinEnabled, onPinChange)
            }
            val visibility = repo.visibilityLabel()
            if (visibility != null || repo.archived) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    visibility?.let { CnbBadge(it) }
                    if (repo.archived) CnbBadge("已归档", containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            repo.description?.takeIf(String::isNotBlank)?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                CnbBadge("★ ${repo.star_count}", containerColor = cnbTintSurface(0.07f),
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                CnbBadge("⑂ ${repo.fork_count}", containerColor = cnbTintSurface(0.07f),
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                repo.language?.takeIf(String::isNotBlank)?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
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
