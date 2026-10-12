package top.maimaioo.cnbapp.android.repository

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class PullRequestRequestGateTest {
    @Test
    fun concurrentOperationsShareTheSameRequestWindow() = runBlocking {
        withTimeout(5_000L) {
            var now = 0L
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val starts = mutableListOf<Long>()
            val gate = PullRequestRequestGate(nowMillis = { now }, wait = { now += it })
            val first = async {
                gate.execute { starts += now; started.complete(Unit); finish.await(); "list" }
            }
            started.await()
            val second = async { gate.execute { starts += now; "detail" } }
            assertEquals(listOf(0L), starts)
            finish.complete(Unit)
            assertEquals("list", first.await())
            assertEquals("detail", second.await())
            assertEquals(listOf(0L, 500L), starts)
        }
    }

    @Test
    fun repeatedLimitsBackOffAndDoNotReplayWrites() = runBlocking {
        var now = 0L
        var sent = 0
        val waits = mutableListOf<Long>()
        val gate = PullRequestRequestGate(nowMillis = { now }, wait = { waits += it; now += it })
        repeat(2) {
            try {
                gate.execute { sent++; throw limited() }
                fail("应返回限流，不能自动重放请求")
            } catch (failure: HttpException) { assertEquals(429, failure.code()) }
        }
        assertEquals(2, sent)
        assertEquals("comments", gate.execute { "comments" })
        assertEquals(listOf(30_000L, 60_000L), waits)
    }

    @Test
    fun longServerRetryAfterIsHonoredWithoutTwoMinuteCap() = runBlocking {
        var now = 0L
        val gate = PullRequestRequestGate(nowMillis = { now }, wait = { now += it })
        try {
            gate.execute { throw limited("600") }
        } catch (_: HttpException) { }
        gate.execute { assertEquals(600_000L, now) }
    }

    @Test
    fun cancellingAWaitingListDoesNotSendItAndKeepsTheSharedCooldown() = runBlocking {
        withTimeout(5_000L) {
            var now = 0L
            var waitCount = 0
            val waiting = CompletableDeferred<Unit>()
            val neverFinished = CompletableDeferred<Unit>()
            val gate = PullRequestRequestGate(nowMillis = { now }, wait = {
                waitCount++
                if (waitCount == 1) { waiting.complete(Unit); neverFinished.await() }
                now += it
            })
            try { gate.execute { throw limited() } } catch (_: HttpException) { }
            var sent = false
            val list = launch { gate.execute { sent = true } }
            waiting.await()
            list.cancelAndJoin()
            assertFalse(sent)
            gate.execute { assertEquals(30_000L, now) }
        }
    }

    private fun limited(retryAfter: String? = null): HttpException {
        val headers = Headers.Builder().apply { retryAfter?.let { add("Retry-After", it) } }.build()
        val raw = okhttp3.Response.Builder().request(Request.Builder().url("https://api.example/").build())
            .protocol(Protocol.HTTP_1_1).code(429).message("Too Many Requests").headers(headers).build()
        return HttpException(Response.error<Unit>("{}".toResponseBody("application/json".toMediaType()), raw))
    }
}
