package top.maimaioo.cnbapp.android.diagnostics

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.maimaioo.cnbapp.android.ui.screens.DiagnosticsScreen

/** 设置导航和独立 Activity 共用导出与清理；保存位置由用户选择，不自动上传日志。 */
@Composable
fun DiagnosticsContent(initialFilter: String = "", onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exportFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by rememberSaveable { mutableStateOf<String?>(null) }
    val saveDocument = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { output ->
                        AppDiagnostics.writeReport(output, exportFilter?.let(DiagnosticFilter::parse))
                    }
                }
                status = "日志已保存"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                status = "保存失败，请重新选择保存位置"
                AppDiagnostics.record("diagnostics", "report_export_failed=true", DiagnosticLevel.WARN, error = failure)
            } finally { busy = false }
        }
    }
    DiagnosticsScreen(
        initialFilter = initialFilter,
        onBack = onBack,
        onExport = { filter ->
            exportFilter = filter
            val date = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
            saveDocument.launch("cnbapp-${if (filter == null) "full" else "filtered"}-$date.log")
        },
        onClear = {
            scope.launch {
                busy = true
                try {
                    AppDiagnostics.clearStoredLogs()
                    status = "日志已清空"
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    status = "清空失败，请稍后重试"
                } finally { busy = false }
            }
        },
        busy = busy,
        status = status,
    )
}
