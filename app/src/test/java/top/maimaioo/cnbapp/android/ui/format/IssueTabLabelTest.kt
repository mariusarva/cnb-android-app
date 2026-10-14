package top.maimaioo.cnbapp.android.ui.format

import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class IssueTabLabelTest {
    private val shanghai = TimeZone.getTimeZone("Asia/Shanghai")

    @Test
    fun usesHolidayLabelOnlyDuringPublishedDaysOff() {
        assertEquals("宜休", issueTabLabelAt(date(2026, Calendar.OCTOBER, 1), shanghai))
        assertEquals("宜休", issueTabLabelAt(date(2026, Calendar.FEBRUARY, 23), shanghai))
        assertEquals("Issue", issueTabLabelAt(date(2026, Calendar.OCTOBER, 8), shanghai))
        assertEquals("Issue", issueTabLabelAt(date(2026, Calendar.OCTOBER, 10), shanghai))
    }

    @Test
    fun evaluatesTheDateInTheDeviceTimeZone() {
        val instant = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
            set(2026, Calendar.SEPTEMBER, 30, 16, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        assertEquals("Issue", issueTabLabelAt(instant, TimeZone.getTimeZone("UTC")))
        assertEquals("宜休", issueTabLabelAt(instant, shanghai))
    }

    @Test
    fun usesDatesLoadedFromTheSubscriptionForFutureYears() {
        assertEquals(
            "宜休",
            issueTabLabelAt(date(2027, Calendar.JANUARY, 1), shanghai, setOf(20270101)),
        )
    }

    private fun date(year: Int, month: Int, day: Int): Long =
        GregorianCalendar(shanghai).apply {
            set(year, month, day, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
}
