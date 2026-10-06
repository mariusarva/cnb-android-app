package top.maimaioo.cnbapp.android.repository

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.maimaioo.cnbapp.android.data.model.Build

class RecentBuildsLoaderTest {
    @Test
    fun fastRepositoryPublishesBeforeSlowRepositoryCompletes() = runBlocking {
        withTimeout(5_000) {
            val slowRelease = CompletableDeferred<Unit>()
            val fastPublished = CompletableDeferred<RecentBuildsSnapshot>()
            val loader = RecentBuildsLoader(fetchBuilds = { repo, limit ->
                assertEquals(100, limit)
                if (repo == "org/slow") slowRelease.await()
                listOf(build(repo, repo.substringAfter('/')))
            })
            val loading = async {
                loader.load(listOf("org/slow", "org/fast"), emptyList())
                    .onEach { if (it.builds.any { build -> build.sn == "fast" }) fastPublished.complete(it) }
                    .toList()
            }

            val partial = fastPublished.await()
            assertEquals(listOf("fast"), partial.builds.map { it.sn })
            assertEquals(1, partial.completedRepos)
            assertFalse(loading.isCompleted)

            slowRelease.complete(Unit)
            assertEquals(2, loading.await().last().completedRepos)
        }
    }

    @Test
    fun failedRepositoryKeepsPreviousRecordsAndReportsPartialFailure() = runBlocking {
        val oldFailed = build("org/failed", "old-failed")
        val oldHealthy = build("org/healthy", "old-healthy")
        val loader = RecentBuildsLoader(fetchBuilds = { repo, _ ->
            if (repo == "org/failed") throw IOException("offline")
            listOf(build(repo, "new-healthy"))
        })

        val snapshots = loader.load(
            listOf("org/failed", "org/healthy"),
            listOf(oldFailed, oldHealthy),
        ).toList()

        assertEquals(setOf(oldFailed, oldHealthy), snapshots.first().builds.toSet())
        assertEquals(setOf("old-failed", "new-healthy"), snapshots.last().builds.map { it.sn }.toSet())
        assertEquals(1, snapshots.last().failedRepos)
        assertEquals(2, snapshots.last().completedRepos)
    }

    @Test
    fun successfulEmptyResponseClearsOnlyThatRepositoriesOldRecords() = runBlocking {
        val oldFailed = build("org/failed", "keep")
        val loader = RecentBuildsLoader(fetchBuilds = { repo, _ ->
            if (repo == "org/failed") throw IOException("offline")
            emptyList()
        })

        val result = loader.load(
            listOf("org/empty", "org/failed"),
            listOf(build("org/empty", "remove"), oldFailed),
        ).last()

        assertEquals(listOf(oldFailed), result.builds)
        assertEquals(1, result.failedRepos)
    }

    @Test
    fun allFailuresAreReportedEvenWhenNoOldRecordsExist() = runBlocking {
        val loader = RecentBuildsLoader(fetchBuilds = { _, _ -> throw IOException("offline") })

        val result = loader.load(listOf("org/a", "org/b"), emptyList()).last()

        assertTrue(result.builds.isEmpty())
        assertEquals(2, result.failedRepos)
        assertEquals(result.totalRepos, result.completedRepos)
    }

    @Test
    fun requestsNeverExceedFourConcurrentRepositories() = runBlocking {
        withTimeout(5_000) {
            val release = CompletableDeferred<Unit>()
            val fourStarted = CompletableDeferred<Unit>()
            var started = 0
            var active = 0
            var maxActive = 0
            val loader = RecentBuildsLoader(fetchBuilds = { _, _ ->
                active++
                started++
                maxActive = maxOf(maxActive, active)
                if (started == 4) fourStarted.complete(Unit)
                try {
                    release.await()
                    emptyList()
                } finally {
                    active--
                }
            })
            val loading = async {
                loader.load((1..8).map { "org/repo-$it" }, emptyList()).last()
            }

            fourStarted.await()
            yield()
            assertEquals(4, started)
            release.complete(Unit)
            assertEquals(8, loading.await().completedRepos)
            assertEquals(4, maxActive)
        }
    }

    @Test
    fun cancelingTheCollectionCancelsInFlightRequests() = runBlocking {
        withTimeout(5_000) {
            val entered = CompletableDeferred<Unit>()
            var requestCanceled = false
            val loader = RecentBuildsLoader(fetchBuilds = { _, _ ->
                entered.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    requestCanceled = true
                }
            })
            val loading = async { loader.load(listOf("org/repo"), emptyList()).collect() }

            entered.await()
            loading.cancelAndJoin()

            assertTrue(requestCanceled)
        }
    }

    @Test
    fun requestCancellationIsNotConvertedToAnEmptyOrFailedSnapshot() = runBlocking {
        withTimeout(5_000) {
            val snapshots = mutableListOf<RecentBuildsSnapshot>()
            val loader = RecentBuildsLoader(fetchBuilds = { _, _ -> throw CancellationException("canceled") })
            var canceled = false

            try {
                loader.load(listOf("org/repo"), emptyList()).toList(snapshots)
            } catch (_: CancellationException) {
                canceled = true
            }

            assertTrue(canceled)
            assertTrue(snapshots.all { it.completedRepos == 0 && it.failedRepos == 0 })
        }
    }

    @Test
    fun snapshotsAreSortedDeduplicatedByRepositoryAndBuildAndLimitedToOneHundred() = runBlocking {
        val loader = RecentBuildsLoader(fetchBuilds = { _, _ ->
            val builds = (1..120).map { index ->
                build("", "build-${index.toString().padStart(3, '0')}", index.toString().padStart(3, '0'))
            }
            builds + builds.last().copy(title = "duplicate", create_time = "999")
        })

        val result = loader.load(listOf("org/repo", "org/repo"), emptyList()).last()

        assertEquals(1, result.totalRepos)
        assertEquals(100, result.builds.size)
        assertEquals("build-120", result.builds.first().sn)
        assertEquals("build-021", result.builds.last().sn)
        assertTrue(result.builds.all { it.displayRepoPath == "org/repo" })
    }

    private fun build(repoPath: String, sn: String, time: String = "2026-10-06T12:00:00Z") =
        Build(repo_path = repoPath, sn = sn, create_time = time)
}
