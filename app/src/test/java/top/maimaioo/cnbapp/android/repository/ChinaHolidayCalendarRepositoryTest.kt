package top.maimaioo.cnbapp.android.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChinaHolidayCalendarRepositoryTest {
    @Test
    fun cacheExpiresAfterOneDayAndOnYearChange() {
        assertTrue(holidayCalendarCacheIsFresh(1_000L, 86_400_999L, 2026, 2026))
        assertFalse(holidayCalendarCacheIsFresh(1_000L, 86_401_000L, 2026, 2026))
        assertFalse(holidayCalendarCacheIsFresh(1_000L, 2_000L, 2026, 2027))
    }

    @Test
    fun readsHolidayEventsAndIgnoresCompensatoryWorkdays() {
        val ics = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            DTSTART;VALUE=DATE:20261001
            SUMMARY:国庆节 假期 第1天/
             共7天
            STATUS:CONFIRMED
            END:VEVENT
            BEGIN:VEVENT
            DTSTART:20261010T090000
            DTEND:20261010T180000
            SUMMARY:国庆节 补班 第1天/共1天
            STATUS:TENTATIVE
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()

        assertEquals(setOf(20261001), parseChinaHolidayCalendar(ics))
    }

    @Test
    fun ignoresCancelledHolidayEvents() {
        val ics = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            DTSTART;VALUE=DATE:20261001
            SUMMARY:国庆节 假期
            STATUS:CANCELLED
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()

        assertEquals(emptySet<Int>(), parseChinaHolidayCalendar(ics))
    }
}
