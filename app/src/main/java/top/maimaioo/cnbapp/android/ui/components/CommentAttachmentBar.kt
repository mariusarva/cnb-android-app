package top.maimaioo.cnbapp.android.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.maimaioo.cnbapp.android.ui.viewmodel.CommentAttachmentItem
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton

@Composable
internal fun CommentAttachmentBar(items: List<CommentAttachmentItem>, enabled: Boolean,
    onPickImages: () -> Unit, onPickFiles: () -> Unit, onRetry: (String) -> Unit, onRemove: (String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.heightIn(max = 140.dp).verticalScroll(rememberScrollState())) {
            items.forEach { item ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.name, maxLines = 1, style = MaterialTheme.typography.bodySmall)
                        if (item.error != null) Text(item.error, color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall)
                        else LinearProgressIndicator(progress = { item.progress / 100f }, modifier = Modifier.fillMaxWidth())
                    }
                    if (item.error != null) TextButton(onClick = { onRetry(item.id) }, enabled = enabled) { Text("重试") }
                    TextButton(onClick = { onRemove(item.id) }, enabled = enabled) { Text("移除") }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onPickImages, enabled = enabled) { Icon(Icons.Default.Image, contentDescription = "添加图片") }
            IconButton(onClick = onPickFiles, enabled = enabled) { Icon(Icons.Default.AttachFile, contentDescription = "添加附件") }
            Text("单个附件最大 50 MB", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
