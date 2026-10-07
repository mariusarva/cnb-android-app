package top.maimaioo.cnbapp.android.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildCachePolicyTest {
    @Test
    fun recognizesOnlyKnownActiveStatusesForPolling() {
        assertTrue(isActiveBuildStatus("running"))
        assertTrue(isActiveBuildStatus("PENDING"))
        assertFalse(isActiveBuildStatus("success"))
        assertFalse(isActiveBuildStatus("unknown"))
    }

    @Test
    fun activeAndTerminalBuildDataUseDifferentCacheLifetimes() {
        assertEquals(ACTIVE_BUILD_CACHE_TTL_NANOS, buildDetailsCacheTtl("running"))
        assertEquals(TERMINAL_BUILD_DETAILS_CACHE_TTL_NANOS, buildDetailsCacheTtl("success"))
        assertEquals(ACTIVE_BUILD_CACHE_TTL_NANOS, stageLogCacheTtl("in_progress"))
        assertEquals(TERMINAL_STAGE_LOG_CACHE_TTL_NANOS, stageLogCacheTtl("failed"))
    }
}
