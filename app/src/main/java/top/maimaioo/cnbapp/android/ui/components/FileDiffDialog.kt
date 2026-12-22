package top.maimaioo.cnbapp.android.ui.components

import top.maimaioo.cnbapp.android.ui.format.formatLineChanges

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import top.maimaioo.cnbapp.android.network.ChangedFile
import top.maimaioo.cnbapp.android.ui.format.DiffLineKind
import top.maimaioo.cnbapp.android.ui.format.parseUnifiedDiff
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.maimaioo.cnbapp.android.ui.components.CnbGlassFullScreenSurface
import top.maimaioo.cnbapp.android.ui.components.LocalMiuixBackdrop
import top.maimaioo.cnbapp.android.ui.components.isGlassSupported

/** 展示已加载的文件 patch；展开、滚动和返回均不再发起网络请求。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileDiffDialog(file: ChangedFile, onDismiss: () -> Unit) {
    val lines = remember(file.patch) { file.patch?.let(::parseUnifiedDiff).orEmpty() }
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val added = if (dark) Color(0xFF81C784) else Color(0xFF216E39)
    val deleted = colors.error
    val digits = remember(lines) { lines.maxOfOrNull { maxOf(it.oldNumber ?: 0, it.newNumber ?: 0) }
        ?.toString()?.length?.coerceAtLeast(3) ?: 3 }
    val glassBackdrop = LocalMiuixBackdrop.current
    val dialogContent: @Composable () -> Unit = {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(file.filename.ifBlank { "文件修改" }, maxLines = 2) },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回文件列表")
                        }
                    },
                )
            },
        ) { padding ->
            Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                Text(
                    "${file.status.orEmpty()} · ${formatLineChanges(file.additions, file.deletions)}",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (file.patch.isNullOrBlank()) {
                    Text(
                        "接口未提供文本差异，可能是二进制文件或差异内容受限。",
                        modifier = Modifier.padding(16.dp),
                        color = colors.onSurfaceVariant,
                    )
                } else {
                    Text(
                        "旧行 / 新行     + 新增     − 删除",
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                    HorizontalDivider()
                    SelectionContainer(modifier = Modifier.weight(1f)) {
                        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
                            items(lines) { line ->
                                val accent = when (line.kind) {
                                    DiffLineKind.ADDED -> added
                                    DiffLineKind.DELETED -> deleted
                                    DiffLineKind.HUNK -> colors.primary
                                    else -> colors.onSurface
                                }
                                val background = when (line.kind) {
                                    DiffLineKind.ADDED, DiffLineKind.DELETED -> accent.copy(alpha = 0.10f)
                                    DiffLineKind.HUNK -> colors.primaryContainer.copy(alpha = 0.35f)
                                    else -> Color.Transparent
                                }
                                Row(modifier = Modifier.fillMaxWidth().background(background)) {
                                    Text(
                                        "${line.oldNumber?.toString().orEmpty().padStart(digits)} " +
                                            line.newNumber?.toString().orEmpty().padStart(digits),
                                        modifier = Modifier.padding(start = 8.dp, end = 12.dp),
                                        color = colors.onSurfaceVariant,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        lineHeight = 20.sp,
                                    )
                                    Text(
                                        line.text.ifEmpty { " " },
                                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                                        color = accent,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        lineHeight = 20.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        if (isGlassSupported && glassBackdrop != null) {
            CnbGlassFullScreenSurface(backdrop = glassBackdrop, modifier = Modifier.fillMaxSize()) {
                dialogContent()
            }
        } else {
            dialogContent()
        }
    }
}
