package top.maimaioo.cnbapp.android.repository

import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CachedRequestTest {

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
