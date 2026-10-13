package top.maimaioo.cnbapp.android.ui.format

import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BuildFormattingTest {
    private val shanghai = TimeZone.getTimeZone("Asia/Shanghai")

    @Test
    fun convertsUtcBuildTimeToDeviceLocalTime() {
        assertEquals(
            "2026-10-07 10:50:23",
            formatBuildTimestamp("2026-10-07T02:50:23.000Z", shanghai, Locale.US),
        )
    }

    @Test
    fun acceptsLowercaseUtcAndOffsetTimestamps() {
        assertEquals(
            "2026-10-07 10:50:23",
            formatBuildTimestamp("2026-10-07T02:50:23.000z", shanghai, Locale.US),
        )
        assertEquals(
            "2026-10-07 10:50:23",
            formatBuildTimestamp("2026-10-07T04:50:23+02:00", shanghai, Locale.US),
        )
    }

    @Test
    fun preservesDateOnlyAndUnrecognizedValues() {
        assertEquals("2026-10-07", formatBuildTimestamp("2026-10-07", shanghai, Locale.US))
        assertEquals("not-a-time", formatBuildTimestamp("not-a-time", shanghai, Locale.US))
        assertNull(formatBuildTimestamp(null, shanghai, Locale.US))
    }

    @Test
    fun acceptsFractionalSecondsWithDifferentPrecisionsAndRejectsImpossibleDates() {
        assertEquals("2026-10-07 10:50:23", formatBuildTimestamp("2026-10-07T02:50:23.1Z", shanghai, Locale.US))
        assertEquals("2026-10-07 10:50:23", formatBuildTimestamp("2026-10-07T02:50:23.123456789Z", shanghai, Locale.US))
        assertEquals("2026-02-30T00:00:00Z", formatBuildTimestamp("2026-02-30T00:00:00Z", shanghai, Locale.US))
    }
}
