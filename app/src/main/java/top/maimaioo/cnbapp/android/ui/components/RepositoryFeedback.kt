package top.maimaioo.cnbapp.android.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 仓库页面共用的失败提示，允许旧内容继续显示；冷却期间禁用重试。 */
@Composable
fun RepositoryFeedback(error: String, enabled: Boolean, onRetry: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(error, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = onRetry, enabled = enabled) { Text("重试") }
    }
}
