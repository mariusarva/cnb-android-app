package top.maimaioo.cnbapp.android.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class ChinaHolidayCalendarRepositoryTest {
    @Test
    fun legacyOfflineCacheCannotEraseBundledCompensatoryWorkdays() {
        assertNull(decodeCachedWorkCalendar("20261001,20261002", null, schema = 0))
        assertEquals(ChinaWorkCalendar(setOf(20261001), setOf(20261010)),
            decodeCachedWorkCalendar("20261001", "20261010", HOLIDAY_CALENDAR_CACHE_SCHEMA))
    }

    @Test
    fun cacheExpiresAfterSevenDaysAndOnYearChange() {
        assertTrue(
            holidayCalendarCacheIsFresh(
                refreshedAtMillis = 1_000L,
                nowMillis = 1_000L + HOLIDAY_CALENDAR_CACHE_TTL_MILLIS - 1,
                refreshedYear = 2026,
                currentYear = 2026,
            ),
        )
        assertFalse(
            holidayCalendarCacheIsFresh(
                refreshedAtMillis = 1_000L,
                nowMillis = 1_000L + HOLIDAY_CALENDAR_CACHE_TTL_MILLIS,
                refreshedYear = 2026,
                currentYear = 2026,
            ),
        )
        assertFalse(holidayCalendarCacheIsFresh(1_000L, 2_000L, 2026, 2027))
    }

    @Test
    fun readsHolidayEventsAndCompensatoryWorkdays() {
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

        assertEquals(ChinaWorkCalendar(setOf(20261001), setOf(20261010)), parseChinaWorkCalendar(ics))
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

        assertEquals(ChinaWorkCalendar(), parseChinaWorkCalendar(ics))
    }

    @Test
    fun expandsAllDayRangesWithAnExclusiveEndAndRejectsInvalidDates() {
        val parsed = parseChinaWorkCalendar("""
            BEGIN:VEVENT
            DTSTART;VALUE=DATE:20261001
            DTEND;VALUE=DATE:20261004
            SUMMARY:国庆节 假期
            END:VEVENT
            BEGIN:VEVENT
            DTSTART;VALUE=DATE:20260230
            SUMMARY:无效 假期
            END:VEVENT
        """.trimIndent())
        assertEquals(setOf(20261001, 20261002, 20261003), parsed.holidayDates)
    }

    @Test
    fun subscribedYearsReplaceFallbackOverridesAndKeepOtherYears() {
        val fallback = ChinaWorkCalendar(setOf(20261001), setOf(20261010))
        val subscribed = ChinaWorkCalendar(setOf(20261002, 20270101), setOf(20261011))
        assertEquals(subscribed, subscribed.withFallback(fallback))
        assertEquals(ChinaWorkCalendar(setOf(20261001, 20270101), setOf(20261010)),
            ChinaWorkCalendar(setOf(20270101)).withFallback(fallback))
    }
}
