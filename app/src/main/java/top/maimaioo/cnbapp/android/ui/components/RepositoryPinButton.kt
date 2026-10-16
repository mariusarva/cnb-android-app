package top.maimaioo.cnbapp.android.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.runtime.Composable
import top.maimaioo.cnbapp.android.data.model.Repo

/** 首页、仓库目录与设置共用同一钉住操作，嵌套按钮不触发仓库跳转。 */
@Composable
fun RepositoryPinButton(repo: Repo, pinned: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    IconToggleButton(checked = pinned, onCheckedChange = onChange, enabled = enabled) {
        Icon(
            imageVector = if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
            contentDescription = "${if (pinned) "解除钉住" else "钉住"} ${repo.name.ifBlank { repo.path.substringAfterLast('/') }}",
        )
    }
}
