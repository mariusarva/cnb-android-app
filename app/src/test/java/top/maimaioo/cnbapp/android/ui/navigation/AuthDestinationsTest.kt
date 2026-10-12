package top.maimaioo.cnbapp.android.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.maimaioo.cnbapp.android.repository.AlphaEligibilityState

class AuthDestinationsTest {
    @Test
    fun signedOutAlwaysStartsAtLoginEvenWithPreviousAlphaGrant() {
        assertEquals(Routes.LOGIN, resolveAuthDestination(false, true, AlphaEligibilityState.Eligible, true))
    }

    @Test
    fun alphaRequiresGrantFromCurrentAccountGeneration() {
        assertEquals(Routes.MAIN, resolveAuthDestination(true, true, AlphaEligibilityState.Eligible, true))
        assertEquals(ALPHA_ACCESS_ROUTE, resolveAuthDestination(true, true, AlphaEligibilityState.Eligible, false))
    }

    @Test
    fun recoveringAndServiceFailuresNeverOpenAlphaBusinessScreens() {
        val blocked = listOf(
            AlphaEligibilityState.SignedOut, AlphaEligibilityState.NotChecked, AlphaEligibilityState.Checking,
            AlphaEligibilityState.RecoveringSession, AlphaEligibilityState.Ineligible, AlphaEligibilityState.ProfileRequired,
            AlphaEligibilityState.Unsupported, AlphaEligibilityState.Unavailable, AlphaEligibilityState.NotRequired,
            AlphaEligibilityState.RateLimited(5),
        )
        blocked.forEach { state ->
            assertEquals(ALPHA_ACCESS_ROUTE, resolveAuthDestination(true, true, state, true))
        }
    }

    @Test
    fun releaseLoginDoesNotDependOnAlphaAvailability() {
        assertEquals(Routes.MAIN, resolveAuthDestination(true, false, AlphaEligibilityState.Unavailable, false))
        assertEquals(Routes.LOGIN, resolveAuthDestination(false, false, AlphaEligibilityState.Eligible, true))
    }

    @Test
    fun loginUpdateAndRecoveryRemainReachableOutsideBusinessGate() {
        assertFalse(isAccountBusinessRoute(null))
        assertFalse(isAccountBusinessRoute(Routes.LOGIN))
        assertFalse(isAccountBusinessRoute(Routes.UPDATE))
        assertFalse(isAccountBusinessRoute(ALPHA_ACCESS_ROUTE))
        listOf(Routes.MAIN, Routes.REPO_DETAIL, Routes.ISSUE_DETAIL, Routes.PR_DETAIL, Routes.BUILD_DETAIL,
            Routes.CODE_BROWSER, Routes.GROUP_REPOS).forEach { assertTrue(isAccountBusinessRoute(it)) }
    }
}
