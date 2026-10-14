package top.maimaioo.cnbapp.android.diagnostics

import top.maimaioo.cnbapp.android.repository.AlphaEligibilityState

/** 使用稳定分类值，Alpha 混淆后的类名不能用于解释资格状态。 */
internal fun AlphaEligibilityState.diagnosticName(): String = when (this) {
    AlphaEligibilityState.NotRequired -> "not_required"
    AlphaEligibilityState.SignedOut -> "signed_out"
    AlphaEligibilityState.NotChecked -> "not_checked"
    AlphaEligibilityState.Checking -> "checking"
    AlphaEligibilityState.RecoveringSession -> "recovering_session"
    AlphaEligibilityState.Eligible -> "eligible"
    AlphaEligibilityState.Ineligible -> "ineligible"
    AlphaEligibilityState.ProfileRequired -> "profile_required"
    AlphaEligibilityState.Unsupported -> "unsupported"
    AlphaEligibilityState.Unavailable -> "unavailable"
    is AlphaEligibilityState.RateLimited -> "rate_limited"
}
