package top.maimaioo.cnbapp.android.utils

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Issue 起止日期属于日历日期；兼容接口返回的 RFC3339 前缀，不按设备时区平移。 */
fun formatIssueDate(value: String?): String? {
    val date = value?.trim()?.takeIf { it.length >= 10 }?.take(10) ?: return null
    return date.takeIf(::isValidIssueDate)
}

/** 校验接口接受的 YYYY-MM-DD 日期，拒绝不存在的日期与宽松格式。 */
fun isValidIssueDate(value: String): Boolean {
    if (!value.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}"))) return false
    val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
        isLenient = false
        timeZone = TimeZone.getTimeZone("UTC")
    }
    val position = ParsePosition(0)
    val parsed = formatter.parse(value, position) ?: return false
    return position.index == value.length && formatter.format(parsed) == value
}
