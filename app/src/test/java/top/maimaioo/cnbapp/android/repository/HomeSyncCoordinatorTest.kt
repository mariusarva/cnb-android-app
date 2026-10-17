package top.maimaioo.cnbapp.android.repository

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import top.maimaioo.cnbapp.android.auth.AccountSessionProvider
import top.maimaioo.cnbapp.android.auth.StoredAccountSession
import top.maimaioo.cnbapp.android.data.local.HomePreferences
import top.maimaioo.cnbapp.android.data.local.HomePreferencesStorage
import top.maimaioo.cnbapp.android.data.model.*
import top.maimaioo.cnbapp.android.network.*

class HomeSyncCoordinatorTest {
    private class Storage : HomePreferencesStorage {
        var value: String? = null
        override fun read() = value
        override fun write(value: String) { this.value = value }
    }
    private class Sessions : AccountSessionProvider {
        override val accountGeneration = MutableStateFlow(1L)
        override val isLoggedIn = true
        override suspend fun requireAccountSession(forceRefresh: Boolean) = StoredAccountSession("test-session", Long.MAX_VALUE)
    }
    private fun state(paths: List<String> = emptyList(), revision: Long = 1) =
        HomeRemoteState(true, 1, revision, 1000, "cards", paths, emptyMap())
    private abstract class Transport : HomeSyncTransport {
        override suspend fun events(receive: (HomeEvent) -> Unit) { awaitCancellation() }
        override suspend fun mutate(request: HomeMutation): HomeMutationResult = error("Unexpected upload")
    }
    private suspend fun until(predicate: () -> Boolean) = withTimeout(5000) { while (!predicate()) delay(5) }

    @Test fun applyingRemoteNeverUploadsAndNotificationsRequireSuccessfulGet() = runBlocking {
        val prefs = HomePreferences(Storage())
        val sessions = Sessions()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val snapshot = state(listOf("team/remote"), 4)
        var reads = 0
        var receiveEvent: ((HomeEvent) -> Unit)? = null
        val blockedRead = CompletableDeferred<HomeReadResult>()
        val transport = object : Transport() {
            override suspend fun read(knownRevision: Long?): HomeReadResult {
                reads++
                return if (reads == 1) HomeReadResult.Snapshot(snapshot) else blockedRead.await()
            }
            override suspend fun events(receive: (HomeEvent) -> Unit) { receiveEvent = receive; awaitCancellation() }
        }
        val coordinator = HomeSyncCoordinator(prefs, transport, sessions, scope, debounceMillis = 0)
        try {
            coordinator.bind("a", 1); coordinator.foreground(true)
            until { prefs.syncFor("a").confirmed?.revision == 4L && receiveEvent != null }
            receiveEvent!!(HomeEvent.Changed(9))
            until { reads >= 2 }
            assertEquals(4L, prefs.syncFor("a").confirmed!!.revision)
            assertTrue(prefs.syncFor("a").pending.isEmpty())
            blockedRead.complete(HomeReadResult.Snapshot(state(listOf("team/new"), 9)))
            until { prefs.syncFor("a").confirmed?.revision == 9L }
            assertEquals(listOf("team/new"), prefs.state.value.accounts["a"]!!.map { it.path })
        } finally { coordinator.close(); scope.cancel() }
    }

    @Test fun cancelledOldAccountReadCannotApplyToNewAccount() = runBlocking {
        val prefs = HomePreferences(Storage())
        val sessions = Sessions()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val transport = object : Transport() {
            var calls = 0
            override suspend fun read(knownRevision: Long?): HomeReadResult {
                calls++
                if (calls == 1) {
                    started.complete(Unit)
                    withContext(NonCancellable) { release.await() }
                    return HomeReadResult.Snapshot(state(listOf("private/old-account"), 7))
                }
                return HomeReadResult.Snapshot(state(listOf("team/new-account"), 2))
            }
        }
        val coordinator = HomeSyncCoordinator(prefs, transport, sessions, scope, debounceMillis = 0)
        try {
            coordinator.bind("a", 1); coordinator.foreground(true); started.await()
            sessions.accountGeneration.value = 2
            coordinator.bind("b", 2)
            release.complete(Unit)
            until { prefs.syncFor("b").confirmed?.revision == 2L }
            assertNull(prefs.syncFor("a").confirmed)
            assertEquals(listOf("team/new-account"), prefs.state.value.accounts["b"]!!.map { it.path })
        } finally { release.complete(Unit); coordinator.close(); scope.cancel() }
    }

    @Test fun missingBackendKeepsLocalAndDoesNotAutoUploadOrClearProjects() = runBlocking {
        val prefs = HomePreferences(Storage())
        prefs.setPinned("a", Repo(path = "private/local"), true)
        val sessions = Sessions()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var reads = 0
        val transport = object : Transport() {
            override suspend fun read(knownRevision: Long?): HomeReadResult {
                reads++; throw HomeSyncFailure(404, "")
            }
        }
        val coordinator = HomeSyncCoordinator(prefs, transport, sessions, scope, debounceMillis = 0)
        try {
            coordinator.bind("a", 1); coordinator.foreground(true)
            until { coordinator.status.value.phase == HomeSyncPhase.UNAVAILABLE }
            val previous = reads
            coordinator.requestCheck(); delay(50)
            assertEquals(previous, reads)
            assertEquals(listOf("private/local"), prefs.state.value.accounts["a"]!!.map { it.path })
            assertNull(prefs.syncFor("a").confirmed)
            assertTrue(prefs.syncFor("a").pending.isNotEmpty())
        } finally { coordinator.close(); scope.cancel() }
    }

    @Test fun pendingUploadIsAcknowledgedWithoutOverwritingNewLocalEdit() = runBlocking {
        val prefs = HomePreferences(Storage())
        prefs.acceptRemote("a", state(), 1000)
        prefs.setPinned("a", Repo(path = "team/first"), true)
        val sessions = Sessions()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var uploads = 0
        val transport = object : Transport() {
            var remote = state()
            override suspend fun read(knownRevision: Long?) = HomeReadResult.Snapshot(remote)
            override suspend fun mutate(request: HomeMutation): HomeMutationResult {
                uploads++
                if (uploads == 1) { started.complete(Unit); release.await() }
                val paths = remote.pinnedPaths + request.operations.filter { it.type == "pin" }.map { it.path!! }
                remote = state(paths.distinct(), remote.revision + 1)
                return HomeMutationResult(remote.revision, remote)
            }
        }
        val coordinator = HomeSyncCoordinator(prefs, transport, sessions, scope, debounceMillis = 0)
        try {
            coordinator.bind("a", 1); coordinator.foreground(true); started.await()
            prefs.setPinned("a", Repo(path = "team/later"), true)
            release.complete(Unit)
            until { prefs.syncFor("a").pending.isEmpty() && coordinator.status.value.phase == HomeSyncPhase.SYNCED }
            assertEquals(listOf("team/first", "team/later"), prefs.state.value.accounts["a"]!!.map { it.path })
            assertEquals(2, uploads)
        } finally { release.complete(Unit); coordinator.close(); scope.cancel() }
    }

    @Test fun remoteSnapshotWaitsUntilDragFinishes() = runBlocking {
        val prefs = HomePreferences(Storage())
        prefs.acceptRemote("a", state(listOf("team/before")), 1000)
        val sessions = Sessions()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val transport = object : Transport() {
            override suspend fun read(knownRevision: Long?): HomeReadResult {
                started.complete(Unit); release.await()
                return HomeReadResult.Snapshot(state(listOf("team/after"), 2))
            }
        }
        val coordinator = HomeSyncCoordinator(prefs, transport, sessions, scope, debounceMillis = 0)
        try {
            coordinator.bind("a", 1); coordinator.foreground(true); started.await()
            coordinator.editing(true); release.complete(Unit); delay(80)
            assertEquals(listOf("team/before"), prefs.state.value.accounts["a"]!!.map { it.path })
            coordinator.editing(false)
            until { prefs.syncFor("a").confirmed?.revision == 2L }
        } finally { release.complete(Unit); coordinator.close(); scope.cancel() }
    }

    @Test fun backgroundClosesEventsAndResumingChecksAgain() = runBlocking {
        val prefs = HomePreferences(Storage())
        val sessions = Sessions()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val opened = CompletableDeferred<Unit>()
        val closed = CompletableDeferred<Unit>()
        var reads = 0
        val transport = object : Transport() {
            override suspend fun read(knownRevision: Long?): HomeReadResult { reads++; return HomeReadResult.Snapshot(state()) }
            override suspend fun events(receive: (HomeEvent) -> Unit) {
                opened.complete(Unit)
                try { awaitCancellation() } finally { closed.complete(Unit) }
            }
        }
        val coordinator = HomeSyncCoordinator(prefs, transport, sessions, scope, debounceMillis = 0)
        try {
            coordinator.bind("a", 1); coordinator.foreground(true); opened.await()
            until { reads > 0 }
            coordinator.foreground(false); withTimeout(3000) { closed.await() }
            val before = reads
            coordinator.foreground(true)
            until { reads > before }
        } finally { coordinator.close(); scope.cancel() }
    }

    @Test fun restartedClientRetriesFrozenMutationBeforeAnyGet() = runBlocking {
        val storage = Storage()
        val original = HomePreferences(storage)
        original.acceptRemote("a", state(), 1000)
        original.setPinned("a", Repo(path = "team/old-request"), true)
        val frozen = original.freezeMutation("a")!!
        val prefs = HomePreferences(storage)
        val sessions = Sessions()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val calls = java.util.Collections.synchronizedList(mutableListOf<String>())
        val remote = state(listOf("team/old-request", "team/other-device"), 4)
        val transport = object : Transport() {
            override suspend fun mutate(request: HomeMutation): HomeMutationResult {
                calls.add("PATCH")
                assertEquals(frozen.request, request)
                return HomeMutationResult(2, remote)
            }
            override suspend fun read(knownRevision: Long?): HomeReadResult {
                calls.add("GET")
                return HomeReadResult.Snapshot(remote)
            }
        }
        val coordinator = HomeSyncCoordinator(prefs, transport, sessions, scope, debounceMillis = 0)
        try {
            coordinator.bind("a", 1); coordinator.foreground(true)
            until { coordinator.status.value.phase == HomeSyncPhase.SYNCED }
            assertEquals("PATCH", calls.first())
            assertEquals(1, calls.count { it == "PATCH" })
            assertNull(prefs.syncFor("a").inFlight)
            assertEquals(remote.pinnedPaths, prefs.state.value.accounts["a"]!!.map { it.path })
        } finally { coordinator.close(); scope.cancel() }
    }
}
