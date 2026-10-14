package top.maimaioo.cnbapp.android.ui.comments

import android.os.SystemClock
import retrofit2.HttpException
import top.maimaioo.cnbapp.android.utils.parseRetryAfterMillis

/** 前台评论刷新节奏；手动刷新也不能绕过服务端限流和失败退避。 */
internal class CommentRefreshPolicy {
    private var nextAutomaticRefreshAt = 0L
    private var retryAllowedAt = 0L
    private var lastRequestAt: Long? = null
    private var failureCount = 0
    var automaticRefreshBlocked = false
        private set

    fun reset() {
        nextAutomaticRefreshAt = 0L
        retryAllowedAt = 0L
        lastRequestAt = null
        failureCount = 0
        automaticRefreshBlocked = false
    }

    fun refreshOnResume() {
        nextAutomaticRefreshAt = 0L
    }

    fun remainingDelay(automatic: Boolean): Long {
        val minimumAt = lastRequestAt?.plus(MINIMUM_REQUEST_INTERVAL_MILLIS) ?: 0L
        val nextAt = if (automatic) {
            maxOf(retryAllowedAt, minimumAt, nextAutomaticRefreshAt)
        } else {
            // 显式刷新可以立即发起；仍必须遵守服务端 Retry-After。
            retryAllowedAt
        }
        return (nextAt - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
    }

    fun requestStarted() {
        lastRequestAt = SystemClock.elapsedRealtime()
    }

    fun requestSucceeded() {
        automaticRefreshBlocked = false
        failureCount = 0
        retryAllowedAt = 0L
        nextAutomaticRefreshAt = SystemClock.elapsedRealtime() + REFRESH_INTERVAL_MILLIS
    }

    fun requestFailed(error: Exception) {
        // 权限或资源终态保留手动重试入口，后台不重复发相同的失败请求。
        automaticRefreshBlocked = error is HttpException && error.code() in listOf(401, 403, 404)
        failureCount = (failureCount + 1).coerceAtMost(5)
        val backoff = (FAILURE_RETRY_MILLIS * (1L shl (failureCount - 1)))
            .coerceAtMost(MAX_FAILURE_RETRY_MILLIS)
        val retryAfter = if (error is HttpException && error.code() == 429) {
            parseRetryAfterMillis(error.response()?.headers()?.get("Retry-After"))
        } else null
        val delay = maxOf(backoff, retryAfter ?: 0L)
        val now = SystemClock.elapsedRealtime()
        // 不截短 Retry-After；过大的服务端数值也不能溢出后立即重试。
        retryAllowedAt = if (delay > Long.MAX_VALUE - now) Long.MAX_VALUE else now + delay
        nextAutomaticRefreshAt = retryAllowedAt
    }
}

private const val REFRESH_INTERVAL_MILLIS = 15_000L
private const val MINIMUM_REQUEST_INTERVAL_MILLIS = 3_000L
private const val FAILURE_RETRY_MILLIS = 30_000L
private const val MAX_FAILURE_RETRY_MILLIS = 300_000L
