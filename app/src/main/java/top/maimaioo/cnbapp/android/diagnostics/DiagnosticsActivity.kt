package top.maimaioo.cnbapp.android.diagnostics

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.maimaioo.cnbapp.android.ui.screens.DiagnosticsScreen
import top.maimaioo.cnbapp.android.ui.theme.CNBTheme

/** 保存位置由用户选择，不申请存储权限，不自动发送或上传日志。 */
open class DiagnosticsActivity : ComponentActivity() {
    private var exportFilter: String? = null
    private var busy by mutableStateOf(false)
    private var status by mutableStateOf<String?>(null)
    private val saveDocument = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) lifecycleScope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { output ->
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!AppDiagnostics.enabled) {
            finish()
            return
        }
        exportFilter = savedInstanceState?.getString("export_filter")
        setContent {
            CNBTheme {
                DiagnosticsScreen(
                    initialFilter = intent.getStringExtra("diagnostic_filter").orEmpty().take(512),
                    onBack = ::finish,
                    onExport = { filter ->
                        exportFilter = filter
                        val date = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
                        saveDocument.launch("cnbapp-${if (filter == null) "full" else "filtered"}-$date.log")
                    },
                    onClear = {
                        lifecycleScope.launch {
                            busy = true
                            try {
                                AppDiagnostics.clearStoredLogs()
                                status = "日志已清空"
                            } catch (failure: Exception) {
                                if (failure is CancellationException) throw failure
                                status = "清空失败，请稍后重试"
                            } finally { busy = false }
                        }
                    },
                    busy = busy,
                    status = status,
                )
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("export_filter", exportFilter)
        super.onSaveInstanceState(outState)
    }
}

fun openDiagnostics(context: Context) {
    if (AppDiagnostics.enabled) context.startActivity(Intent(context, DiagnosticsActivity::class.java))
}
