package top.maimaioo.cnbapp.android.ui.format

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.util.Calendar
import java.util.TimeZone
import kotlinx.coroutines.delay
import top.maimaioo.cnbapp.android.repository.ChinaHolidayCalendarRepository
import top.maimaioo.cnbapp.android.repository.ChinaWorkCalendar

// 离线首次启动的 2026 年回退值；补班日期与现用公开日历在 2026-10-18 核对。
private val fallbackHolidayRanges = mapOf(
    2026 to listOf(101..103, 215..223, 404..406, 501..505, 619..621, 925..927, 1001..1007),
)

internal fun issueTabLabelAt(epochMillis: Long, timeZone: TimeZone): String {
    return issueTabLabelAt(epochMillis, timeZone, bundledWorkCalendar)
}

internal fun issueTabLabelAt(epochMillis: Long, timeZone: TimeZone, calendar: ChinaWorkCalendar): String {
    val date = Calendar.getInstance(timeZone).apply { timeInMillis = epochMillis }
    val dateKey = date.get(Calendar.YEAR) * 10_000 +
        (date.get(Calendar.MONTH) + 1) * 100 + date.get(Calendar.DAY_OF_MONTH)
    return when {
        dateKey in calendar.workdayDates -> "Issue"
        dateKey in calendar.holidayDates -> "宜休"
        date.get(Calendar.DAY_OF_WEEK) in setOf(Calendar.SATURDAY, Calendar.SUNDAY) -> "宜休"
        else -> "Issue"
    }
}

@Composable
fun rememberIssueTabLabel(): String {
    val context = LocalContext.current.applicationContext
    val timeZone = rememberDeviceTimeZone()
    var nowMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var calendar by remember { mutableStateOf(bundledWorkCalendar) }
    val repository = remember(context) { ChinaHolidayCalendarRepository(context) }

    LaunchedEffect(repository) {
        while (true) {
            repository.loadCalendar()?.let { calendar = it.withFallback(bundledWorkCalendar) }
            delay(CALENDAR_REFRESH_CHECK_MILLIS)
        }
    }

    LaunchedEffect(timeZone.id) {
        while (true) {
            val now = System.currentTimeMillis()
            nowMillis = now
            val nextMidnight = Calendar.getInstance(timeZone).apply {
                timeInMillis = now
                add(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            delay(minOf(nextMidnight - now, 60_000L).coerceAtLeast(1L))
        }
    }

    return issueTabLabelAt(nowMillis, timeZone, calendar)
}

private val bundledHolidayDates = fallbackHolidayRanges.getValue(2026)
    .flatMap { range -> range.map { 2026 * 10_000 + it } }
    .toSet()

private val bundledWorkCalendar = ChinaWorkCalendar(
    holidayDates = bundledHolidayDates,
    workdayDates = setOf(20260104, 20260214, 20260228, 20260509, 20260920, 20261010),
)

private const val CALENDAR_REFRESH_CHECK_MILLIS = 12 * 60 * 60 * 1_000L
