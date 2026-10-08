package top.maimaioo.cnbapp.android.ui.format

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private val isoDateOnly = Regex("\\d{4}-\\d{2}-\\d{2}")
private val isoDateTimePatterns = listOf(
    "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
    "yyyy-MM-dd'T'HH:mm:ssXXX",
    "yyyy-MM-dd'T'HH:mm:ss.SSSXX",
    "yyyy-MM-dd'T'HH:mm:ssXX",
    "yyyy-MM-dd'T'HH:mm:ss.SSSX",
    "yyyy-MM-dd'T'HH:mm:ssX",
    "yyyy-MM-dd'T'HH:mm:ss.SSS",
    "yyyy-MM-dd'T'HH:mm:ss",
)

/** 将服务端 ISO 时间转换为设备本地时间；日期值或无法识别的值保持原样。 */
fun formatBuildTimestamp(
    value: String?,
    timeZone: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.getDefault(),
): String? {
    val input = value?.trim()?.takeIf(String::isNotEmpty) ?: return null
    if (isoDateOnly.matches(input)) return input

    val normalized = if (input.endsWith('z', ignoreCase = true)) {
        input.dropLast(1) + "Z"
    } else {
        input
    }
    val parsed = isoDateTimePatterns.firstNotNullOfOrNull { pattern ->
        val parser = SimpleDateFormat(pattern, Locale.US).apply {
            isLenient = false
            this.timeZone = timeZone
        }
        val position = ParsePosition(0)
        parser.parse(normalized, position)?.takeIf { position.index == normalized.length }
    } ?: return input

    return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", locale).apply {
        this.timeZone = timeZone
    }.format(parsed)
}

fun formatBuildDuration(durationMillis: Long): String {
    val seconds = durationMillis / 1_000L
    return if (seconds < 60) {
        "${seconds}s"
    } else {
        "${seconds / 60}m ${seconds % 60}s"
    }
}
