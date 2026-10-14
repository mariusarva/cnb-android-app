package top.maimaioo.cnbapp.android.repository

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import top.maimaioo.cnbapp.android.data.model.NpcCatalogState
import top.maimaioo.cnbapp.android.data.model.NpcRepositoryEntry

class NpcCatalogPreloaderTest {
    @Test
    fun sessionStartPreloadsCachedEntriesBeforeDirectoryRequestCompletes() = runBlocking {
        withTimeout(5_000) {
            val entries = listOf(NpcRepositoryEntry("npc/CodeBuddy"))
            val preloaded = CompletableDeferred<List<NpcRepositoryEntry>>()
            val loading = CompletableDeferred<Unit>()
            val preloader = NpcCatalogPreloader(
                this,
                MutableStateFlow(NpcCatalogState(entries)),
                loadCatalog = {
                    loading.complete(Unit)
                    awaitCancellation()
                },
                preloadEntries = { preloaded.complete(it) },
            )
            try {
                preloader.start()
                assertEquals(entries, preloaded.await())
                loading.await()
            } finally {
                preloader.stop()
            }
        }
    }

    @Test
    fun directoryUpdatesPreloadWithoutOpeningCommentCandidates() = runBlocking {
        withTimeout(5_000) {
            val state = MutableStateFlow(NpcCatalogState())
            val entries = listOf(NpcRepositoryEntry("npc/hok"))
            val preloaded = CompletableDeferred<List<NpcRepositoryEntry>>()
            val preloader = NpcCatalogPreloader(
                this,
                state,
                loadCatalog = { state.value = NpcCatalogState(entries) },
                preloadEntries = { if (it.isNotEmpty()) preloaded.complete(it) },
            )
            try {
                preloader.start()
                assertEquals(entries, preloaded.await())
            } finally {
                preloader.stop()
            }
        }
    }

    @Test
    fun repeatedStartDeduplicatesLoadAndLogoutCancelsIt() = runBlocking {
        withTimeout(5_000) {
            var loads = 0
            val started = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            val preloader = NpcCatalogPreloader(
                this,
                MutableStateFlow(NpcCatalogState()),
                loadCatalog = { force ->
                    assertFalse(force)
                    loads++
                    started.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled.complete(Unit)
                    }
                },
                preloadEntries = {},
            )
            try {
                preloader.start()
                preloader.start()
                preloader.refresh()
                started.await()
                assertEquals(1, loads)
                preloader.stop()
                cancelled.await()
                preloader.refresh(force = true)
                assertEquals(1, loads)
            } finally {
                preloader.stop()
            }
        }
    }
}
