package top.maimaioo.cnbapp.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import top.maimaioo.cnbapp.android.data.model.Repo

/** 首页、仓库目录与设置共用同一钉住操作，嵌套按钮不触发仓库跳转。 */
@Composable
fun RepositoryPinButton(repo: Repo, pinned: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Box(contentAlignment = Alignment.Center) {
        if (pinned) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(cnbTintSurface(0.12f)))
        }
        IconToggleButton(
            checked = pinned,
            onCheckedChange = onChange,
            modifier = Modifier.size(36.dp),
            enabled = enabled,
        ) {
            Icon(
                imageVector = if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                contentDescription = "${if (pinned) "解除钉住" else "钉住"} ${repo.name.ifBlank { repo.path.substringAfterLast('/') }}",
                tint = if (pinned) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
