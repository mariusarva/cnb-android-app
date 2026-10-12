package top.maimaioo.cnbapp.android.debug

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import top.maimaioo.cnbapp.android.ui.theme.CNBTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DebugConsoleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CNBTheme {
                DebugConsoleScreen(
                    initialFilter = intent.getStringExtra("diagnostic_filter").orEmpty().take(512),
                    onBack = ::finish,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DebugConsoleScreen(initialFilter: String, onBack: () -> Unit) {
    val entries by AppDiagnostics.entries.collectAsState()
    var filterParameters by rememberSaveable { mutableStateOf(initialFilter) }
    val filter = remember(filterParameters) { DiagnosticFilter.parse(filterParameters) }
    val filteredEntries = remember(entries, filter) { entries.filter(filter::matches) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val logText = filteredEntries.joinToString("\n") { it.asLine() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Debug 控制台", fontWeight = FontWeight.Bold)
                        Text("仅当前 Debug 构建可用", fontSize = 11.sp, fontWeight = FontWeight.Normal)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("CNB Debug Log", logText))
                        },
                        enabled = filteredEntries.isNotEmpty(),
                    ) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = "复制筛选后的脱敏日志")
                    }
                    IconButton(onClick = AppDiagnostics::clear, enabled = entries.isNotEmpty()) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = "清空日志")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary,
                    navigationIconContentColor = MaterialTheme.colorScheme.onPrimary,
                    actionIconContentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                ConfigurationCard()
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
                            "暂无诊断事件。返回登录页后重新发起一次操作。"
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
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = parameters,
            onValueChange = onParametersChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("筛选参数") },
            placeholder = { Text("category=avatar result=success") },
            supportingText = {
                Text(
                    if (isValid) {
                        "category、level、result 支持逗号多值；query 筛选文字，留空显示全部。"
                    } else {
                        "level 支持 info/warn/error，result 支持 event/start/success/failure。"
                    },
                )
            },
            isError = !isValid,
            maxLines = 3,
        )
        Text(
            "显示 $shownCount / $totalCount 条；复制会使用当前筛选条件。",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun ConfigurationCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("运行配置", fontWeight = FontWeight.Bold)
            Text("应用：${BuildConfig.APPLICATION_ID} ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", fontSize = 12.sp)
            Text("OAuth 模式：${BuildConfig.CNB_OAUTH_MODE}", fontSize = 12.sp)
            val clientId = BuildConfig.CNB_OAUTH_CLIENT_ID
            if (BuildConfig.CNB_OAUTH_MODE.equals("broker", ignoreCase = true)) {
                Text("CNB client_id：仅由 AuthService 持有，APK 不配置", fontSize = 12.sp)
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
            Text("AuthService 地址：${BuildConfig.CNB_AUTH_SERVICE_BASE_URL}", fontSize = 12.sp)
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
    Text(
        text = entry.asLine(),
        modifier = Modifier.fillMaxWidth(),
        color = color,
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
    )
}

private fun DiagnosticEntry.asLine(): String {
    val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()).format(Date(timestampMillis))
    return "$time ${asLogMessage()}"
}
