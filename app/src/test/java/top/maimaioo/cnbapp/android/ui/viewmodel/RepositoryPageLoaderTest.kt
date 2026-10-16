package top.maimaioo.cnbapp.android.ui.viewmodel

import java.io.IOException
import kotlinx.coroutines.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class RepositoryPageLoaderTest {
    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Test
    fun firstPageIsLoadedOnceAndFurtherPagesAreExplicit() {
        val scope = scope()
        try {
            val requests = mutableListOf<Int>()
            val loader = RepositoryPageLoader(scope, Int::toString, { page, _ ->
                requests += page
                (1..20).map { it + (page - 1) * 20 }
            })
            loader.loadInitial()
            loader.loadInitial()
            assertEquals(listOf(1), requests)
            assertEquals((1..20).toList(), loader.state.value.items)
            loader.loadMore()
            assertEquals(listOf(1, 2), requests)
            assertEquals((1..40).toList(), loader.state.value.items)
        } finally { scope.cancel() }
    }

    @Test
    fun failedNextPageKeepsContentAndRetriesThatPage() {
        val scope = scope()
        try {
            var fail = true
            val requests = mutableListOf<Int>()
            val loader = RepositoryPageLoader(scope, Int::toString, { page, _ ->
                requests += page
                if (page == 2 && fail) throw IOException("offline")
                if (page == 1) (1..20).toList() else listOf(21)
            })
            loader.loadInitial()
            loader.loadMore()
            assertEquals((1..20).toList(), loader.state.value.items)
            assertNotNull(loader.state.value.error)
            loader.loadInitial()
            assertEquals(listOf(1, 2), requests)
            fail = false
            loader.retry()
            assertEquals(listOf(1, 2, 2), requests)
            assertEquals((1..21).toList(), loader.state.value.items)
            assertFalse(loader.state.value.hasMore)
            assertNull(loader.state.value.error)
        } finally { scope.cancel() }
    }

    @Test
    fun refreshKeepsContentOnFailureAndForcesFollowingPagesOnSuccess() {
        val scope = scope()
        try {
            var fail = false
            val requests = mutableListOf<Pair<Int, Boolean>>()
            val loader = RepositoryPageLoader(scope, Int::toString, { page, force ->
                requests += page to force
                if (fail) throw IOException("offline")
                (1..20).map { it + (page - 1) * 20 + if (force) 100 else 0 }
            })
            loader.loadInitial()
            loader.loadMore()
            fail = true
            loader.refresh()
            assertEquals((1..40).toList(), loader.state.value.items)
            fail = false
            loader.retry()
            assertEquals((101..120).toList(), loader.state.value.items)
            loader.loadMore()
            assertEquals(2 to true, requests.last())
            assertEquals((101..140).toList(), loader.state.value.items)
        } finally { scope.cancel() }
    }

    @Test
    fun repeatedFullPagesAndEmptyResultsTerminatePagination() {
        val scope = scope()
        try {
            val loader = RepositoryPageLoader(scope, Int::toString, { _, _ -> (1..20).toList() })
            loader.loadInitial()
            loader.loadMore()
            assertEquals((1..20).toList(), loader.state.value.items)
            assertFalse(loader.state.value.hasMore)
            val empty = RepositoryPageLoader<Int>(scope, Int::toString, { _, _ -> emptyList() })
            empty.loadInitial()
            assertTrue(empty.state.value.loaded)
            assertFalse(empty.state.value.hasMore)
        } finally { scope.cancel() }
    }

    @Test
    fun clearRejectsALateResponseEvenWhenTheSourceIgnoresCancellation() = runBlocking {
        val scope = scope()
        try {
            val release = CompletableDeferred<Unit>()
            var calls = 0
            val loader = RepositoryPageLoader(scope, Int::toString, { _, _ ->
                calls++
                if (calls == 1) withContext(NonCancellable) { release.await(); listOf(1) } else listOf(2)
            })
            loader.loadInitial()
            loader.clear()
            loader.loadInitial()
            release.complete(Unit)
            yield()
            assertEquals(listOf(2), loader.state.value.items)
            assertFalse(loader.state.value.loading)
        } finally { scope.cancel() }
    }

    @Test
    fun forbiddenNextPageClearsPrivateContentAndRetryStartsFromFirstPage() {
        val scope = scope()
        try {
            var forbidden = true
            val requests = mutableListOf<Int>()
            val loader = RepositoryPageLoader(scope, Int::toString, { page, _ ->
                requests += page
                if (page == 2 && forbidden) throw HttpException(Response.error<Any>(403, "denied".toResponseBody()))
                (1..20).toList()
            })
            loader.loadInitial()
            loader.loadMore()
            assertTrue(loader.state.value.items.isEmpty())
            assertFalse(loader.state.value.loaded)
            forbidden = false
            loader.retry()
            assertEquals(listOf(1, 2, 1), requests)
        } finally { scope.cancel() }
    }

    @Test
    fun rateLimitBlocksManualRequestsAndNeverRetriesAutomatically() {
        val scope = scope()
        try {
            var calls = 0
            val loader = RepositoryPageLoader<Int>(scope, Int::toString, { _, _ ->
                calls++
                val raw = okhttp3.Response.Builder()
                    .request(okhttp3.Request.Builder().url("https://api.cnb.cool/org/repo").build())
                    .protocol(okhttp3.Protocol.HTTP_1_1).code(429).message("rate limit")
                    .header("Retry-After", "120").build()
                val failure = HttpException(Response.error<Any>("slow".toResponseBody(), raw))
                assertEquals(120_000L, repositoryRetryDelay(failure))
                throw failure
            })
            loader.loadInitial()
            loader.retry()
            loader.refresh()
            assertEquals(1, calls)
            assertFalse(loader.state.value.canRetry)
            assertFalse(loader.state.value.loading)
            loader.clear()
            assertTrue(loader.state.value.canRetry)
        } finally { scope.cancel() }
    }
}
