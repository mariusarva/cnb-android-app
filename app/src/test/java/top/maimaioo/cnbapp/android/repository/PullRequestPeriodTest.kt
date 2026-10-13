package top.maimaioo.cnbapp.android.repository

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import top.maimaioo.cnbapp.android.data.model.PullRequest
import top.maimaioo.cnbapp.android.utils.parseCnbTimestamp

class PullRequestPeriodTest {
    @Test
    fun rangesUseCalendarMonthsAndHandleMonthEndAndLeapYear() {
        val now = checkNotNull(parseCnbTimestamp("2026-10-14T23:00:00Z")).time
        assertEquals("2026-07-14", PullRequestPeriod.THREE_MONTHS.updatedTimeBegin(now))
        assertEquals("2026-09-14", PullRequestPeriod.ONE_MONTH.updatedTimeBegin(now))
        assertEquals("2026-04-14", PullRequestPeriod.SIX_MONTHS.updatedTimeBegin(now))
        assertEquals("2025-10-14", PullRequestPeriod.ONE_YEAR.updatedTimeBegin(now))
        assertNull(PullRequestPeriod.ALL.updatedTimeBegin(now))
        val monthEnd = checkNotNull(parseCnbTimestamp("2024-05-31T00:00:00Z")).time
        assertEquals("2024-02-29", PullRequestPeriod.THREE_MONTHS.updatedTimeBegin(monthEnd))
    }

    @Test
    fun cachePreviewUsesUpdateTimeAndHonorsUtcBoundaryAndMissingFields() {
        val cutoff = checkNotNull(parseCnbTimestamp("2026-07-14T00:00:00Z")).time
        assertTrue(PullRequest(created_at = "2020-01-01T00:00:00Z", updated_at = "2026-07-14T00:00:00Z").updatedSince(cutoff))
        assertFalse(PullRequest(updated_at = "2026-07-14T00:30:00+08:00").updatedSince(cutoff))
        assertTrue(PullRequest(updated_at = "2026-07-13T23:30:00-01:00").updatedSince(cutoff))
        assertTrue(PullRequest(created_at = "2026-07-15T00:00:00Z").updatedSince(cutoff))
        assertFalse(PullRequest(created_at = "2025-01-01T00:00:00Z", updated_at = "invalid").updatedSince(cutoff))
        assertFalse(PullRequest().updatedSince(cutoff))
        assertTrue(PullRequest().updatedSince(null))
        assertTrue(PullRequest(updated_at = "2026-07-14T00:00:00.123456789Z").updatedSince(cutoff))
    }

    @Test
    fun oldPersistedKeysDecodeWithoutDateAndRemainDifferentFromFilteredKeys() {
        val old = Json.decodeFromString<PullRequestPageKey>(
            """{"repoPath":"org/repo","state":"all","authors":"me","assignees":null,"page":1,"pageSize":20}""",
        )
        assertNull(old.updatedTimeBegin)
        assertNotEquals(old, old.copy(updatedTimeBegin = "2026-07-14"))
    }
}
