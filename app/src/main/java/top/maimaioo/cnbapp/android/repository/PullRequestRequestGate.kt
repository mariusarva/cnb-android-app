package top.maimaioo.cnbapp.android.repository

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException
import top.maimaioo.cnbapp.android.utils.parseRetryAfterMillis
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel

/** PR 列表、详情及评论共用节奏和限流冷却；等待可取消，不自动重放写请求。 */
internal class PullRequestRequestGate(
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    private val mutex = Mutex()
    private var nextRequestAt = 0L
    private var intervalMillis = 500L
    private var consecutiveLimits = 0

    suspend fun <T> execute(request: suspend () -> T): T = mutex.withLock {
        val remaining = nextRequestAt - nowMillis()
        if (remaining > 0L) {
            AppDiagnostics.record("pr-rate-limit", "queue_wait_ms=$remaining interval_ms=$intervalMillis")
            wait(remaining)
        }
        nextRequestAt = after(intervalMillis)
        try {
            request().also { consecutiveLimits = 0 }
        } catch (failure: HttpException) {
            if (failure.code() == 429) {
                consecutiveLimits = (consecutiveLimits + 1).coerceAtMost(5)
                val backoff = (30_000L * (1L shl (consecutiveLimits - 1))).coerceAtMost(300_000L)
                val retryAfter = parseRetryAfterMillis(failure.response()?.headers()?.get("Retry-After")) ?: 0L
                // 不截短服务端 Retry-After；无 header 时也不能每 5 秒继续扫描一个仓库。
                nextRequestAt = maxOf(nextRequestAt, after(maxOf(backoff, retryAfter)))
                intervalMillis = 1_000L
                AppDiagnostics.record("pr-rate-limit", "HTTP 429 backoff_ms=${maxOf(backoff, retryAfter)} consecutive=$consecutiveLimits", DiagnosticLevel.WARN)
            }
            throw failure
        }
    }

    private fun after(delayMillis: Long): Long {
        val now = nowMillis()
        return if (now > Long.MAX_VALUE - delayMillis) Long.MAX_VALUE else now + delayMillis
    }
}
