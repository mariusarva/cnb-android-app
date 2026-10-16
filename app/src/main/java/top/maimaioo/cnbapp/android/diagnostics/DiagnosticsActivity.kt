package top.maimaioo.cnbapp.android.diagnostics

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import top.maimaioo.cnbapp.android.ui.theme.CNBTheme

/** 登录与资格页继续使用独立诊断入口；设置内复用相同内容并保留导航栈。 */
open class DiagnosticsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!AppDiagnostics.enabled) {
            finish()
            return
        }
        setContent {
            CNBTheme {
                DiagnosticsContent(
                    initialFilter = intent.getStringExtra("diagnostic_filter").orEmpty().take(512),
                    onBack = ::finish,
                )
            }
        }
    }

}

fun openDiagnostics(context: Context) {
    if (AppDiagnostics.enabled) context.startActivity(Intent(context, DiagnosticsActivity::class.java))
}
