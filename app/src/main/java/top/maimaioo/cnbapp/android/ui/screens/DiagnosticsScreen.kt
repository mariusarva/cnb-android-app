package top.maimaioo.cnbapp.android.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticEntry
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticFilter
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import top.maimaioo.cnbapp.android.ui.components.CnbSolidCard
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.TextField

@Composable
fun DiagnosticsScreen(
    initialFilter: String,
    onBack: () -> Unit,
    onExport: (String?) -> Unit,
    onClear: () -> Unit,
    busy: Boolean,
    status: String?,
) {
    val entries by AppDiagnostics.entries.collectAsState()
    var filterParameters by rememberSaveable { mutableStateOf(initialFilter) }
    val filter = remember(filterParameters) { DiagnosticFilter.parse(filterParameters) }
    val filteredEntries = remember(entries, filter) { entries.filter(filter::matches) }
    val context = androidx.compose.ui.platform.LocalContext.current

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "诊断日志",
                subtitle = "Debug / Alpha 本地记录",
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            // 剪贴板有 Binder 大小限制；完整历史使用文件导出，避免复制大栈导致闪退。
                            val recentLines = ArrayDeque<String>()
                            var characters = 0
                            for (entry in filteredEntries.asReversed()) {
                                val line = entry.asLine()
                                if (characters + line.length + 1 > 64 * 1024) break
                                recentLines.addFirst(line)
                                characters += line.length + 1
                            }
                            runCatching {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("CNB Debug Log", recentLines.joinToString("\n")))
                            }.onSuccess {
                                val message = if (recentLines.size < filteredEntries.size) "已复制最近记录；完整内容请导出日志" else "日志已复制"
                                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                            }.onFailure {
                                Toast.makeText(context, "复制失败，请使用文件导出", Toast.LENGTH_SHORT).show()
                                AppDiagnostics.record("diagnostics", "clipboard_failed=true", DiagnosticLevel.WARN, error = it)
                            }
                        },
                        enabled = filteredEntries.isNotEmpty(),
                    ) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = "复制筛选后的脱敏日志")
                    }
                    IconButton(onClick = onClear, enabled = !busy) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = "清空日志")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                ConfigurationCard()
            }
            item {
                CnbSolidCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 18.dp,
                    contentPadding = PaddingValues(16.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("保留最近 7 天，最多 10 MiB；包含重启前记录与崩溃调用栈。")
                        Button(
                            onClick = { onExport(null) },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            cornerRadius = 16.dp,
                        ) {
                            Text(if (busy) "正在处理…" else "导出完整日志")
                        }
                        TextButton(onClick = { onExport(filterParameters) }, enabled = !busy && filter.isValid) {
                            Text("导出筛选日志")
                        }
                        status?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
            item {
                DiagnosticFilterCard(
                    parameters = filterParameters,
                    onParametersChange = { filterParameters = it },
                    isValid = filter.isValid,
                    shownCount = filteredEntries.size,
                    totalCount = entries.size,
                )
            }
            if (filteredEntries.isEmpty()) {
                item {
                    Text(
                        if (entries.isEmpty()) {
                            "暂无诊断事件。返回后重新进行一次操作。"
                        } else {
                            "暂无符合筛选条件的诊断事件。"
                        },
                        modifier = Modifier.padding(8.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                itemsIndexed(filteredEntries.asReversed()) { _, entry ->
                    DiagnosticRow(entry)
                }
            }
        }
    }
}

@Composable
private fun DiagnosticFilterCard(
    parameters: String,
    onParametersChange: (String) -> Unit,
    isValid: Boolean,
    shownCount: Int,
    totalCount: Int,
) {
    CnbSolidCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 18.dp,
        contentPadding = PaddingValues(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TextField(
                value = parameters,
                onValueChange = onParametersChange,
                modifier = Modifier.fillMaxWidth(),
                label = "筛选参数",
                useLabelAsPlaceholder = true,
                maxLines = 3,
                cornerRadius = 16.dp,
            )
            Text(
                text = "category=avatar result=success",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
            )
            Text(
                text = if (isValid) {
                    "category、level、result 支持逗号多值；query 筛选文字，留空显示全部。"
                } else {
                    "level 支持 info/warn/error，result 支持 event/start/success/failure/cancelled。"
                },
                color = if (isValid) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                fontSize = 12.sp,
            )
            Text(
                "显示最近记录中的 $shownCount / $totalCount 条；复制最多 65536 个字符，文件导出包含保留期内的历史记录。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun ConfigurationCard() {
    CnbSolidCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 18.dp,
        contentPadding = PaddingValues(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("运行配置", fontWeight = FontWeight.Bold)
            Text("应用：${BuildConfig.APPLICATION_ID} ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", fontSize = 12.sp)
            Text("提交：${BuildConfig.CNB_BUILD_COMMIT}", fontSize = 12.sp)
            Text("OAuth 模式：${BuildConfig.CNB_OAUTH_MODE}", fontSize = 12.sp)
            val clientId = BuildConfig.CNB_OAUTH_CLIENT_ID
            if (BuildConfig.CNB_OAUTH_MODE.equals("broker", ignoreCase = true)) {
                Text("CNB client_id：仅由 App Service 持有，APK 不配置", fontSize = 12.sp)
            } else {
                val configured = clientId.isNotBlank()
                Text(
                    if (configured) {
                        "公开 client_id：已配置，长度 ${clientId.length}，指纹 ${AppDiagnostics.fingerprint(clientId)}"
                    } else {
                        "公开 client_id：未配置"
                    },
                    fontSize = 12.sp,
                )
            }
            Text("CNB OAuth 地址：${BuildConfig.CNB_WEB_BASE_URL}", fontSize = 12.sp)
            Text("App Service 地址：${BuildConfig.CNB_APP_SERVICE_BASE_URL}", fontSize = 12.sp)
            Text("诊断日志不包含 token、secret、device_code、poll_token 或请求体。", fontSize = 12.sp)
        }
    }
}

@Composable
private fun DiagnosticRow(entry: DiagnosticEntry) {
    val color = when (entry.level) {
        DiagnosticLevel.INFO -> MaterialTheme.colorScheme.onSurface
        DiagnosticLevel.WARN -> MaterialTheme.colorScheme.tertiary
        DiagnosticLevel.ERROR -> MaterialTheme.colorScheme.error
    }
    CnbSolidCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 14.dp,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = entry.asLine(),
            modifier = Modifier.fillMaxWidth(),
            color = color,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
        )
    }
}
