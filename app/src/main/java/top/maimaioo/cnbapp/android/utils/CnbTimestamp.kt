package top.maimaioo.cnbapp.android.utils

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private val timestampPatterns = listOf(
    "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
    "yyyy-MM-dd'T'HH:mm:ssXXX",
    "yyyy-MM-dd'T'HH:mm:ss.SSSXX",
    "yyyy-MM-dd'T'HH:mm:ssXX",
    "yyyy-MM-dd'T'HH:mm:ss.SSSX",
    "yyyy-MM-dd'T'HH:mm:ssX",
    "yyyy-MM-dd'T'HH:mm:ss.SSS",
    "yyyy-MM-dd'T'HH:mm:ss",
    "yyyy-MM-dd",
)
private val fractionalSeconds = Regex("(T\\d{2}:\\d{2}:\\d{2})\\.([0-9]{1,9})(?=Z|z|[+-]|$)")

/** 共用 ISO 时间解析；有偏移时尊重服务端偏移，无偏移时使用调用方指定时区。 */
fun parseCnbTimestamp(value: String?, timeZone: TimeZone = TimeZone.getDefault()): Date? {
    val input = value?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val millis = fractionalSeconds.replace(input) { match ->
        match.groupValues[1] + "." + match.groupValues[2].take(3).padEnd(3, '0')
    }
    val normalized = if (millis.endsWith('z', ignoreCase = true)) millis.dropLast(1) + "Z" else millis
    return timestampPatterns.firstNotNullOfOrNull { pattern ->
        val parser = SimpleDateFormat(pattern, Locale.US).apply {
            isLenient = false
            this.timeZone = timeZone
        }
        val position = ParsePosition(0)
        parser.parse(normalized, position)?.takeIf { position.index == normalized.length }
    }
}
