package top.maimaioo.cnbapp.android.diagnostics

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import top.maimaioo.cnbapp.android.BuildConfig
import java.security.MessageDigest
import java.util.Locale

enum class DiagnosticLevel {
    INFO,
    WARN,
    ERROR,
}

enum class DiagnosticResult {
    EVENT,
    START,
    SUCCESS,
    FAILURE,
}

internal fun String?.toSafeDiagnosticIdentifier(): String? =
    this?.takeIf { value ->
        value.length in 1..128 && value.all { char ->
            char.isLetterOrDigit() || char in "-_.:"
        }
    }

data class DiagnosticEntry(
    val timestampMillis: Long,
    val level: DiagnosticLevel,
    val category: String,
    val message: String,
    val result: DiagnosticResult = DiagnosticResult.EVENT,
) {
    /** 稳定字段便于控制台、导出文本和 logcat 使用同一组筛选参数。 */
    fun asLogMessage(): String =
        "category=$category level=${level.name} result=${result.name.lowercase(Locale.ROOT)} $message"
}

/**
 * Debug 可记录全部诊断；Alpha 仅记录 CNB API 和头像的脱敏摘要，包括成功事件。
 *
 * 诊断内容必须是经过筛选的事件摘要，不允许把请求体、令牌、设备码或授权码写入这里。
 */
object AppDiagnostics {

    private const val TAG = "CNBDebug"
    private const val MAX_ENTRIES = 200

    private val lock = Any()
    private val _entries = MutableStateFlow<List<DiagnosticEntry>>(emptyList())
    val entries: StateFlow<List<DiagnosticEntry>> = _entries.asStateFlow()

    fun record(
        category: String,
        message: String,
        level: DiagnosticLevel = DiagnosticLevel.INFO,
        result: DiagnosticResult = if (level == DiagnosticLevel.INFO) {
            DiagnosticResult.EVENT
        } else {
            DiagnosticResult.FAILURE
        },
    ) {
        val alphaAllowedCategory = category == "cnb-api" || category == "avatar"
        if (!BuildConfig.DEBUG &&
            !(BuildConfig.CNB_ALPHA_API_DIAGNOSTICS && alphaAllowedCategory)
        ) return
        val safeMessage = sanitize(message)
        val entry = DiagnosticEntry(
            timestampMillis = System.currentTimeMillis(),
            level = level,
            category = category.toSafeDiagnosticIdentifier() ?: "event",
            message = safeMessage,
            result = result,
        )
        synchronized(lock) {
            _entries.value = (_entries.value + entry).takeLast(MAX_ENTRIES)
        }
        // JVM 单元测试使用 Android 桩；诊断输出失败不能影响认证或网络逻辑。
        runCatching {
            Log.println(level.logPriority, TAG, entry.asLogMessage())
        }
    }

    fun clear() {
        synchronized(lock) {
            _entries.value = emptyList()
        }
    }

    /** 返回可在控制台显示的 client_id 指纹，不返回原值。 */
    fun fingerprint(value: String): String = sha256(value).take(12)

    /** 单元测试可复用的通用敏感字段脱敏逻辑。 */
    internal fun sanitize(value: String): String {
        var result = value
        result = result.replace(
            Regex("(?i)\\b(access_token|refresh_token|client_secret|device_code|poll_token|code_verifier)\\b\\s*[\\\"']?\\s*([:=])\\s*[\\\"']?[^\\\"'\\s,;&]+"),
            "$1$2<redacted>",
        )
        result = result.replace(
            Regex("(?i)\\bAuthorization\\b\\s*[\\\"']?\\s*([:=])\\s*[\\\"']?Bearer\\s+[^\\\"'\\s,;&]+"),
            "Authorization$1 Bearer <redacted>",
        )
        return result
    }

    private fun sha256(value: String): String = MessageDigest
        .getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private val DiagnosticLevel.logPriority: Int
        get() = when (this) {
            DiagnosticLevel.INFO -> Log.INFO
            DiagnosticLevel.WARN -> Log.WARN
            DiagnosticLevel.ERROR -> Log.ERROR
        }
}
