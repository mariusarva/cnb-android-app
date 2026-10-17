package top.maimaioo.cnbapp.android.repository

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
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
            assertEquals(0, calls.count { it == "GET" })
            assertNull(prefs.syncFor("a").inFlight)
            assertEquals(remote.pinnedPaths, prefs.state.value.accounts["a"]!!.map { it.path })
        } finally { coordinator.close(); scope.cancel() }
    }

    @Test fun connectionDuplicateHintsAndUnchangedEditsShareOneInitialRead() = runBlocking {
        val prefs = HomePreferences(Storage())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val reads = AtomicInteger()
        val receiveEvent = CompletableDeferred<(HomeEvent) -> Unit>()
        val release = CompletableDeferred<Unit>()
        val transport = object : Transport() {
            override suspend fun read(knownRevision: Long?): HomeReadResult {
                reads.incrementAndGet(); release.await()
                return HomeReadResult.Snapshot(state())
            }
            override suspend fun events(receive: (HomeEvent) -> Unit) {
                receive(HomeEvent.Connected); receive(HomeEvent.Changed(1))
                receiveEvent.complete(receive); awaitCancellation()
            }
        }
        val coordinator = HomeSyncCoordinator(prefs, transport, Sessions(), scope, debounceMillis = 0)
        try {
            coordinator.bind("a", 1); coordinator.foreground(true)
            val receive = receiveEvent.await()
            until { reads.get() == 1 }
            release.complete(Unit)
            until { coordinator.status.value.phase == HomeSyncPhase.SYNCED }
            repeat(3) { receive(HomeEvent.Changed(1)); receive(HomeEvent.Changed(0)) }
            coordinator.editing(true); coordinator.editing(false)
            prefs.setLayout("a", top.maimaioo.cnbapp.android.data.local.HomeLayout.CARDS)
            prefs.setPinned("a", Repo(path = "team/absent"), false)
            delay(100)
            assertEquals(1, reads.get())
        } finally { release.complete(Unit); coordinator.close(); scope.cancel() }
    }

    @Test fun localUploadAndItsOwnNotificationDoNotAddGetRequests() = runBlocking {
        val prefs = HomePreferences(Storage())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val reads = AtomicInteger()
        val uploads = AtomicInteger()
        val receiveEvent = CompletableDeferred<(HomeEvent) -> Unit>()
        val release = CompletableDeferred<Unit>()
        val transport = object : Transport() {
            override suspend fun read(knownRevision: Long?): HomeReadResult {
                reads.incrementAndGet(); return HomeReadResult.Snapshot(state())
            }
            override suspend fun events(receive: (HomeEvent) -> Unit) {
                receive(HomeEvent.Connected); receiveEvent.complete(receive); awaitCancellation()
            }
            override suspend fun mutate(request: HomeMutation): HomeMutationResult {
                uploads.incrementAndGet()
                receiveEvent.await()(HomeEvent.Changed(2))
                release.await()
                return HomeMutationResult(2, state(listOf("team/new"), 2))
            }
        }
        val coordinator = HomeSyncCoordinator(prefs, transport, Sessions(), scope, debounceMillis = 0)
        try {
            coordinator.bind("a", 1); coordinator.foreground(true)
            until { coordinator.status.value.phase == HomeSyncPhase.SYNCED }
            receiveEvent.await()
            prefs.setPinned("a", Repo(path = "team/new"), true)
            until { uploads.get() == 1 }
            release.complete(Unit)
            until { prefs.syncFor("a").pending.isEmpty() && coordinator.status.value.phase == HomeSyncPhase.SYNCED }
            delay(100)
            assertEquals(1, reads.get())
            assertEquals(1, uploads.get())
            assertEquals(2L, prefs.syncFor("a").confirmed!!.revision)
        } finally { release.complete(Unit); coordinator.close(); scope.cancel() }
    }

    @Test fun directUploadConflictUsesReturnedSnapshotWithoutAnotherRead() = runBlocking {
        val prefs = HomePreferences(Storage())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val reads = AtomicInteger()
        val uploads = AtomicInteger()
        val transport = object : Transport() {
            override suspend fun read(knownRevision: Long?): HomeReadResult {
                reads.incrementAndGet(); return HomeReadResult.Snapshot(state())
            }
            override suspend fun mutate(request: HomeMutation): HomeMutationResult {
                uploads.incrementAndGet()
                assertEquals(1L, request.baseRevision)
                throw HomeSyncFailure(409, "home_pin_conflict",
                    state(listOf("team/other"), 3).copy(removalRevisions = mapOf("team/old-pin" to 3L)), listOf("team/old-pin"))
            }
        }
        val coordinator = HomeSyncCoordinator(prefs, transport, Sessions(), scope, debounceMillis = 0)
        try {
            coordinator.bind("a", 1); coordinator.foreground(true)
            until { coordinator.status.value.phase == HomeSyncPhase.SYNCED }
            prefs.setPinned("a", Repo(path = "team/old-pin"), true)
            until { prefs.syncFor("a").confirmed?.revision == 3L && coordinator.status.value.phase == HomeSyncPhase.SYNCED }
            delay(100)
            assertEquals(1, reads.get()); assertEquals(1, uploads.get())
            assertEquals(listOf("team/other"), prefs.state.value.accounts["a"]!!.map { it.path })
        } finally { coordinator.close(); scope.cancel() }
    }

    @Test fun manualCheckOrNewerHintDuringReadIsNotLost() = runBlocking {
        for (manual in listOf(false, true)) {
            val prefs = HomePreferences(Storage())
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val reads = AtomicInteger()
            val receiveEvent = CompletableDeferred<(HomeEvent) -> Unit>()
            val release = CompletableDeferred<Unit>()
            val transport = object : Transport() {
                override suspend fun read(knownRevision: Long?): HomeReadResult {
                    if (reads.incrementAndGet() == 1) { release.await(); return HomeReadResult.Snapshot(state()) }
                    assertEquals(1L, knownRevision)
                    return if (manual) HomeReadResult.Unchanged(1) else HomeReadResult.Snapshot(state(listOf("team/newer"), 2))
                }
                override suspend fun events(receive: (HomeEvent) -> Unit) {
                    receiveEvent.complete(receive); awaitCancellation()
                }
            }
            val coordinator = HomeSyncCoordinator(prefs, transport, Sessions(), scope, debounceMillis = 0)
            try {
                coordinator.bind("a", 1); coordinator.foreground(true)
                until { reads.get() == 1 }
                if (manual) coordinator.requestCheck() else receiveEvent.await()(HomeEvent.Changed(2))
                release.complete(Unit)
                until { reads.get() == 2 && coordinator.status.value.phase == HomeSyncPhase.SYNCED }
                assertEquals(if (manual) 1L else 2L, prefs.syncFor("a").confirmed?.revision)
                delay(100)
                assertEquals(2, reads.get())
            } finally { release.complete(Unit); coordinator.close(); scope.cancel() }
        }
    }

    @Test fun staleResponseBelowNotificationRevisionBacksOffInsteadOfLooping() = runBlocking {
        val prefs = HomePreferences(Storage())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val reads = AtomicInteger()
        val receiveEvent = CompletableDeferred<(HomeEvent) -> Unit>()
        val transport = object : Transport() {
            override suspend fun read(knownRevision: Long?): HomeReadResult =
                HomeReadResult.Snapshot(state(revision = if (reads.incrementAndGet() == 1) 1 else 2))
            override suspend fun events(receive: (HomeEvent) -> Unit) {
                receiveEvent.complete(receive); awaitCancellation()
            }
        }
        val coordinator = HomeSyncCoordinator(prefs, transport, Sessions(), scope, debounceMillis = 0)
        try {
            coordinator.bind("a", 1); coordinator.foreground(true)
            until { coordinator.status.value.phase == HomeSyncPhase.SYNCED }
            receiveEvent.await()(HomeEvent.Changed(3))
            until { coordinator.status.value.phase == HomeSyncPhase.FAILED }
            delay(100)
            assertEquals(2, reads.get())
            assertEquals(1L, prefs.syncFor("a").confirmed?.revision)
        } finally { coordinator.close(); scope.cancel() }
    }

    @Test fun eventReconnectStillChecksOnceEvenWhenRevisionIsUnchanged() = runBlocking {
        val prefs = HomePreferences(Storage())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val reads = AtomicInteger()
        val connected = AtomicInteger()
        val reconnect = CompletableDeferred<Unit>()
        val transport = object : Transport() {
            override suspend fun read(knownRevision: Long?): HomeReadResult {
                reads.incrementAndGet()
                return if (knownRevision == null) HomeReadResult.Snapshot(state()) else HomeReadResult.Unchanged(knownRevision)
            }
            override suspend fun events(receive: (HomeEvent) -> Unit) {
                receive(HomeEvent.Connected); receive(HomeEvent.Changed(1))
                if (connected.incrementAndGet() == 1) reconnect.await() else awaitCancellation()
            }
        }
        val coordinator = HomeSyncCoordinator(prefs, transport, Sessions(), scope, debounceMillis = 0)
        try {
            coordinator.bind("a", 1); coordinator.foreground(true)
            until { coordinator.status.value.phase == HomeSyncPhase.SYNCED && connected.get() == 1 }
            reconnect.complete(Unit)
            until { connected.get() == 2 && reads.get() == 2 && coordinator.status.value.phase == HomeSyncPhase.SYNCED }
            delay(100)
            assertEquals(2, reads.get())
        } finally { reconnect.complete(Unit); coordinator.close(); scope.cancel() }
    }

    @Test fun pollingCountsFromLastSuccessfulContactAndUsesLightweightRevisionCheck() = runBlocking {
        for (healthy in listOf(false, true)) {
            val prefs = HomePreferences(Storage())
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val reads = AtomicInteger()
            val clock = AtomicLong()
            val opened = CompletableDeferred<Unit>()
            val interval = if (healthy) 300_000L else 60_000L
            val transport = object : Transport() {
                override suspend fun read(knownRevision: Long?): HomeReadResult {
                    reads.incrementAndGet()
                    return if (knownRevision == null) HomeReadResult.Snapshot(state()) else HomeReadResult.Unchanged(knownRevision)
                }
                override suspend fun events(receive: (HomeEvent) -> Unit) {
                    if (healthy) receive(HomeEvent.Connected)
                    opened.complete(Unit); awaitCancellation()
                }
                override suspend fun mutate(request: HomeMutation) = HomeMutationResult(2, state(listOf("team/pinned"), 2))
            }
            val coordinator = HomeSyncCoordinator(prefs, transport, Sessions(), scope,
                now = clock::get, debounceMillis = 0, pollIntervalMillis = 10)
            try {
                coordinator.bind("a", 1); coordinator.foreground(true); opened.await()
                until { coordinator.status.value.phase == HomeSyncPhase.SYNCED }
                clock.set(interval - 1); delay(60)
                assertEquals(1, reads.get())
                // 上传本身返回最新完整配置，因此应延后下一次兜底检查。
                prefs.setPinned("a", Repo(path = "team/pinned"), true)
                until { prefs.syncFor("a").confirmed?.revision == 2L && coordinator.status.value.phase == HomeSyncPhase.SYNCED }
                clock.set(interval); delay(60)
                assertEquals(1, reads.get())
                clock.set(interval * 2 - 1)
                until { reads.get() == 2 && coordinator.status.value.phase == HomeSyncPhase.SYNCED }
                assertEquals(2L, prefs.syncFor("a").confirmed!!.revision)
                delay(60)
                assertEquals(2, reads.get())
            } finally { coordinator.close(); scope.cancel() }
        }
    }
}
