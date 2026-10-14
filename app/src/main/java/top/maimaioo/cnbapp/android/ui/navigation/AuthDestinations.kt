package top.maimaioo.cnbapp.android.ui.navigation

import top.maimaioo.cnbapp.android.repository.AlphaEligibilityState

internal const val ALPHA_ACCESS_ROUTE = "alpha-access"

/** 先登录，再判断同一账号代次的 Alpha 资格；恢复失败不能被解释为无资格。 */
internal fun resolveAuthDestination(
    isLoggedIn: Boolean,
    alphaRequired: Boolean,
    eligibility: AlphaEligibilityState,
    eligibilityMatchesAccount: Boolean,
): String = when {
    !isLoggedIn -> Routes.LOGIN
    !alphaRequired -> Routes.MAIN
    eligibility == AlphaEligibilityState.Eligible && eligibilityMatchesAccount -> Routes.MAIN
    else -> ALPHA_ACCESS_ROUTE
}

/** 登录和公开更新始终可达，其余路由均为账号业务页。 */
internal fun isAccountBusinessRoute(route: String?): Boolean =
    route != null && route !in setOf(Routes.LOGIN, Routes.UPDATE, ALPHA_ACCESS_ROUTE)
