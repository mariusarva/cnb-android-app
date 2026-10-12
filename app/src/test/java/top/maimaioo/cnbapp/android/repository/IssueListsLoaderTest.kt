package top.maimaioo.cnbapp.android.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import top.maimaioo.cnbapp.android.data.model.Issue

class IssueListsLoaderTest {
    @Test
    fun openResultsAreVisibleBeforeClosedRequestsComplete() = runBlocking {
        withTimeout(5_000L) {
            val requests = mutableListOf<String>()
            val snapshots = mutableListOf<IssueLists>()
            val closedStarted = CompletableDeferred<Unit>()
            val finishClosed = CompletableDeferred<Unit>()
            val loader = IssueListsLoader(
                fetchAssigned = { state ->
                    requests += "assigned:$state"
                    if (state == "closed") { closedStarted.complete(Unit); finishClosed.await() }
                    listOf(Issue(number = "assigned-$state", state = state))
                },
                fetchCreated = { state ->
                    requests += "created:$state"
                    if (state == "closed") finishClosed.await()
                    listOf(Issue(number = "created-$state", state = state))
                },
            )
            val previous = IssueLists(createdClosed = listOf(Issue(number = "cached", state = "closed")))
            val load = async { loader.load(previous).collect { snapshots += it } }
            closedStarted.await()
            assertEquals(setOf("assigned:open", "created:open"), requests.take(2).toSet())
            assertEquals(1, snapshots.size)
            assertEquals("assigned-open", snapshots.single().assignedOpen.single().number)
            assertEquals("created-open", snapshots.single().createdOpen.single().number)
            assertEquals(previous.createdClosed, snapshots.single().createdClosed)
            finishClosed.complete(Unit)
            load.await()
            assertEquals("created-closed", snapshots.last().createdClosed.single().number)
        }
    }

    @Test
    fun closedFailureKeepsThePublishedOpenSnapshot() = runBlocking {
        val snapshots = mutableListOf<IssueLists>()
        val loader = IssueListsLoader(
            fetchAssigned = { state ->
                if (state == "closed") throw java.io.IOException("fixture")
                listOf(Issue(number = "1", state = state))
            },
            fetchCreated = { state -> listOf(Issue(number = "2", state = state)) },
        )
        try {
            loader.load().collect { snapshots += it }
            fail("应保留关闭请求错误供 UI 重试")
        } catch (_: java.io.IOException) { }
        assertEquals(1, snapshots.size)
        assertEquals("1", snapshots.single().assignedOpen.single().number)
        assertEquals("2", snapshots.single().createdOpen.single().number)
    }

    @Test
    fun cancellationDuringOpenPhaseDoesNotStartClosedRequests() = runBlocking {
        withTimeout(5_000L) {
            val started = CompletableDeferred<Unit>()
            val waiting = CompletableDeferred<Unit>()
            val requests = mutableListOf<String>()
            val loader = IssueListsLoader(
                fetchAssigned = { state ->
                    requests += state
                    started.complete(Unit)
                    waiting.await()
                    emptyList()
                },
                fetchCreated = { state -> requests += state; emptyList() },
            )
            val load = launch { loader.load().collect { fail("取消后不得发布") } }
            started.await()
            load.cancelAndJoin()
            assertTrue(load.isCancelled)
            assertFalse(requests.contains("closed"))
        }
    }
}
