package top.maimaioo.cnbapp.android.repository

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class KeyedCachedRequestTest {
    @Test
    fun stalePreviewRevalidatesAndForceRefreshBypassesFreshness() = runBlocking {
        var now = 0L
        var requests = 0
        val cache = KeyedCachedRequest<String, Int>(2, 10L, 100L, { now })
        suspend fun read(force: Boolean = false) = cache.get("pr", force) { ++requests }
        assertEquals(1, read())
        assertEquals(1, read())
        assertEquals(2, read(true))
        now = 11L
        assertEquals(2, cache.peek("pr"))
        assertEquals(3, read())
        now = 112L
        assertNull(cache.peek("pr"))
        assertEquals(4, read())
    }

    @Test
    fun transientFailurePreservesSnapshotButAccessDenialRemovesIt() = runBlocking {
        val cache = KeyedCachedRequest<String, String>(2, 10L)
        cache.get("pr") { "cached" }
        try {
            cache.get("pr", true) { throw IOException("offline") }
            fail("应报告网络失败")
        } catch (_: IOException) { }
        assertEquals("cached", cache.peek("pr"))
        try {
            cache.get("pr", true) { throw HttpException(Response.error<String>(403, "".toResponseBody())) }
            fail("应报告权限失效")
        } catch (_: HttpException) { }
        assertNull(cache.peek("pr"))
    }

    @Test
    fun concurrentRequestsDeduplicateAndNewSessionDoesNotJoinOldRequest() = runBlocking {
        val cache = KeyedCachedRequest<String, String>(2, 10L)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = async {
            try {
                cache.get("pr") { entered.complete(Unit); release.await(); "old" }
                false
            } catch (_: CancellationException) { true }
        }
        entered.await()
        val second = async {
            try {
                cache.get("pr") { error("同一代次重复请求") }
                false
            } catch (_: CancellationException) { true }
        }
        yield()
        cache.clear()
        assertEquals("new", cache.get("pr") { "new" })
        release.complete(Unit)
        assertTrue(first.await())
        assertTrue(second.await())
        assertEquals("new", cache.peek("pr"))
    }

    @Test
    fun boundsAndOversizedReplacementDoNotRetainOldData() = runBlocking {
        val cache = KeyedCachedRequest<String, String>(2, 10L, cacheable = { it.length < 10 })
        cache.get("a") { "a" }
        cache.get("b") { "b" }
        cache.get("c") { "c" }
        assertNull(cache.peek("a"))
        cache.get("b", true) { "a very large patch" }
        assertNull(cache.peek("b"))
        assertEquals(mapOf("c" to "c"), cache.snapshot())
    }
}
