package top.maimaioo.cnbapp.android.ui.format

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import top.maimaioo.cnbapp.android.utils.parseCnbTimestamp

private val isoDateOnly = Regex("\\d{4}-\\d{2}-\\d{2}")

/** 将服务端 ISO 时间转换为设备本地时间；日期值或无法识别的值保持原样。 */
fun formatBuildTimestamp(
    value: String?,
    timeZone: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.getDefault(),
): String? {
    val input = value?.trim()?.takeIf(String::isNotEmpty) ?: return null
    if (isoDateOnly.matches(input)) return input

    val parsed = parseCnbTimestamp(input, timeZone) ?: return input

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
