package top.maimaioo.cnbapp.android.repository

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import top.maimaioo.cnbapp.android.data.model.PullRequest
import top.maimaioo.cnbapp.android.utils.parseCnbTimestamp

enum class PullRequestPeriod(val label: String, private val months: Int?) {
    ONE_MONTH("最近 1 个月", 1),
    THREE_MONTHS("最近 3 个月", 3),
    SIX_MONTHS("最近 6 个月", 6),
    ONE_YEAR("最近 12 个月", 12),
    ALL("全部时间", null);

    /** CNB 接受 YYYY-MM-DD；按 UTC 日历月回推，包含起始日期，避免把三个月当成 90 天。 */
    fun updatedTimeBegin(nowMillis: Long = System.currentTimeMillis()): String? {
        val count = months ?: return null
        val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.ROOT).apply {
            timeInMillis = nowMillis
            add(Calendar.MONTH, -count)
        }
        return SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
            timeZone = calendar.timeZone
        }.format(calendar.time)
    }
}

/** 旧缓存先按同一时间下限过滤；缺少有效时间的条目仅在全部时间中展示。 */
internal fun PullRequest.updatedSince(lowerBoundMillis: Long?): Boolean {
    if (lowerBoundMillis == null) return true
    val utc = TimeZone.getTimeZone("UTC")
    val updated = parseCnbTimestamp(updated_at, utc) ?: parseCnbTimestamp(created_at, utc) ?: return false
    return updated.time >= lowerBoundMillis
}
