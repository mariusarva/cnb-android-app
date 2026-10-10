package top.maimaioo.cnbapp.android.utils

import java.text.SimpleDateFormat
import java.util.Locale

/** 解析 Retry-After 的秒数或 HTTP 日期；非法值由调用方使用自己的退避策略。 */
internal fun parseRetryAfterMillis(value: String?): Long? {
    val normalized = value?.trim()?.takeIf(String::isNotEmpty) ?: return null
    normalized.toLongOrNull()?.let { seconds ->
        if (seconds < 0L) return 0L
        return if (seconds > Long.MAX_VALUE / 1_000L) Long.MAX_VALUE else seconds * 1_000L
    }
    val date = runCatching {
        SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
            isLenient = false
        }.parse(normalized)
    }.getOrNull() ?: return null
    val delay = date.time - System.currentTimeMillis()
    return delay.coerceAtLeast(0L)
}
