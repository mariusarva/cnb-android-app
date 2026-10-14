package top.maimaioo.cnbapp.android.repository

import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CachedRequestTest {

    @Test
    fun forbiddenRefreshEvictsPreviouslyVisibleData() = runBlocking {
        val cache = CachedRequest<String>(ttlNanos = Long.MAX_VALUE)
        cache.get { "private-data" }
        val failure = retrofit2.HttpException(retrofit2.Response.error<String>(403,
            "denied".toResponseBody()))
        assertTrue(runCatching { cache.get(forceRefresh = true) { throw failure } }.isFailure)
        assertEquals("recovered", cache.get { "recovered" })
    }

    @Test
    fun explicitRefreshBypassesFreshValuesAndFailureKeepsTheLastSuccess() = runBlocking {
        val cache = CachedRequest<String>(ttlNanos = Long.MAX_VALUE)
        assertEquals("first", cache.get { "first" })
        assertEquals("second", cache.get(forceRefresh = true) { "second" })
        assertTrue(runCatching { cache.get(forceRefresh = true) { throw IOException("offline") } }.isFailure)
        assertEquals("second", cache.get { error("有效缓存不应触网") })
    }

    @Test
    fun concurrentForcedRefreshesShareTheResultThatCompletedWhileWaiting() = runBlocking {
        val cache = CachedRequest<String>(ttlNanos = Long.MAX_VALUE)
        cache.get { "first" }
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val requests = (1..3).map {
            async {
                cache.get(forceRefresh = true) {
                    calls++
                    entered.complete(Unit)
                    release.await()
                    "second"
                }
            }
        }
        entered.await()
        kotlinx.coroutines.yield()
        release.complete(Unit)
        assertEquals(listOf("second", "second", "second"), requests.map { it.await() })
        assertEquals(1, calls)
    }

    @Test
    fun concurrentCallersShareOneInFlightRequest() = runBlocking {
        withTimeout(5_000) {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val requestCount = AtomicInteger(0)
            val cache = CachedRequest<String>(ttlNanos = 1_000_000_000L)

            val requests = (1..8).map {
                async {
                    cache.get {
                        requestCount.incrementAndGet()
                        entered.complete(Unit)
                        release.await()
                        "shared-value"
                    }
                }
            }

            entered.await()
            assertEquals(1, requestCount.get())
            release.complete(Unit)

            assertEquals(List(8) { "shared-value" }, requests.map { it.await() })
            assertEquals(1, requestCount.get())
        }
    }

    @Test
    fun successfulValueExpiresAtTheConfiguredTtl() = runBlocking {
        var now = 0L
        var requestCount = 0
        val cache = CachedRequest<String>(
            ttlNanos = 100L,
            nanoTime = { now },
        )

        assertEquals("value-1", cache.get { requestCount++; "value-$requestCount" })
        now = 99L
        assertEquals("value-1", cache.get { requestCount++; "value-$requestCount" })
        now = 100L
        assertEquals("value-2", cache.get { requestCount++; "value-$requestCount" })
        assertEquals(2, requestCount)
    }

    @Test
    fun failedRequestIsNotCached() = runBlocking {
        val requestCount = AtomicInteger(0)
        val cache = CachedRequest<String>(ttlNanos = 1_000_000_000L)

        var failed = false
        try {
            cache.get {
                requestCount.incrementAndGet()
                throw IOException("offline")
            }
        } catch (_: IOException) {
            failed = true
        }
        assertTrue(failed)

        assertEquals("recovered", cache.get {
            requestCount.incrementAndGet()
            "recovered"
        })
        assertEquals(2, requestCount.get())
    }

    @Test
    fun clearInvalidatesInFlightRequestAndAllowsAnewRequestToSucceed() = runBlocking {
        withTimeout(5_000) {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val requestCount = AtomicInteger(0)
            val cache = CachedRequest<String>(ttlNanos = 1_000_000_000L)

            val oldRequest = async {
                runCatching {
                    cache.get {
                        requestCount.incrementAndGet()
                        entered.complete(Unit)
                        release.await()
                        "stale-value"
                    }
                }
            }
            entered.await()
            cache.clear()
            release.complete(Unit)

            val oldResult = oldRequest.await()
            assertTrue(oldResult.isFailure)
            assertTrue(oldResult.exceptionOrNull() is kotlinx.coroutines.CancellationException)

            assertEquals("fresh-value", cache.get {
                requestCount.incrementAndGet()
                "fresh-value"
            })
            assertEquals(2, requestCount.get())
        }
    }
}
