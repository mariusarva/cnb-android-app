package top.maimaioo.cnbapp.android.ui.format

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import java.util.Calendar
import java.util.TimeZone
import kotlinx.coroutines.delay

// 按国务院年度安排维护，仅记录放假日区间，不包含调休上班日。
private val mainlandChinaHolidayRanges = mapOf(
    2026 to listOf(101..103, 215..223, 404..406, 501..505, 619..621, 925..927, 1001..1007),
)

internal fun issueTabLabelAt(epochMillis: Long, timeZone: TimeZone): String {
    val date = Calendar.getInstance(timeZone).apply { timeInMillis = epochMillis }
    val monthDay = (date.get(Calendar.MONTH) + 1) * 100 + date.get(Calendar.DAY_OF_MONTH)
    return if (mainlandChinaHolidayRanges[date.get(Calendar.YEAR)]?.any { monthDay in it } == true) {
        "宜休"
    } else {
        "Issue"
    }
}

@Composable
fun rememberIssueTabLabel(): String {
    val timeZone = rememberDeviceTimeZone()
    var nowMillis by remember { mutableStateOf(System.currentTimeMillis()) }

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

    return issueTabLabelAt(nowMillis, timeZone)
}
