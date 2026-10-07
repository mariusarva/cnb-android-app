package top.maimaioo.cnbapp.android.repository

import java.io.IOException
import java.net.SocketTimeoutException
import okhttp3.ResponseBody.Companion.toResponseBody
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
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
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
    fun transientNetworkFailureRetriesOnceAndDoesNotPublishTheTemporaryFailure() = runBlocking {
        var requests = 0
        val loader = RecentBuildsLoader(
            fetchBuilds = { repo, _ ->
                requests++
                if (requests == 1) throw IOException("temporarily offline")
                listOf(build(repo, "recovered"))
            },
            transientRetryDelayMillis = 0,
        )

        val snapshots = loader.load(listOf("org/repo"), emptyList()).toList()

        assertEquals(2, requests)
        assertTrue(snapshots.all { it.failedRepositories.isEmpty() })
        assertEquals(listOf("recovered"), snapshots.last().builds.map { it.sn })
    }

    @Test
    fun httpFailuresAreNotAutomaticallyRetried() = runBlocking {
        var requests = 0
        val loader = RecentBuildsLoader(
            fetchBuilds = { _, _ ->
                requests++
                throw HttpException(Response.error<Any>(403, "forbidden".toResponseBody()))
            },
            transientRetryDelayMillis = 0,
        )

        val result = loader.load(listOf("org/private"), emptyList()).last()

        assertEquals(1, requests)
        assertEquals(BuildLoadFailureKind.HTTP, result.failedRepositories.single().kind)
        assertEquals(403, result.failedRepositories.single().statusCode)
    }

    @Test
    fun httpFailuresKeepTheFullRepositoryPathAndStatusWithoutDiscardingPreviousBuilds() = runBlocking {
        val statusByRepo = linkedMapOf(
            "org/team/forbidden" to 403,
            "org/team/not-found" to 404,
            "other/team/rate-limited" to 429,
        )
        val previous = statusByRepo.keys.map { build(it, "old") }
        val loader = RecentBuildsLoader(fetchBuilds = { repo, _ ->
            throw HttpException(Response.error<Any>(statusByRepo.getValue(repo), "private-response-body".toResponseBody()))
        })

        val result = loader.load(statusByRepo.keys.toList(), previous).last()

        assertEquals(
            statusByRepo.map { (repo, status) -> BuildLoadFailure(repo, BuildLoadFailureKind.HTTP, status) }.toSet(),
            result.failedRepositories.toSet(),
        )
        assertEquals(previous.toSet(), result.builds.toSet())
        assertEquals(3, result.failedRepos)
        assertFalse(result.failedRepositories.toString().contains("private-response-body"))
    }

    @Test
    fun timeoutNetworkResponseAndUnknownFailuresAreClassifiedWithoutExceptionMessages() = runBlocking {
        val privateMessage = "private-server-diagnostic"
        val errorByRepo = linkedMapOf(
            "org/team/timeout" to SocketTimeoutException(privateMessage),
            "org/team/offline" to IOException(privateMessage),
            "org/team/invalid-response" to SerializationException(privateMessage),
            "org/team/unexpected" to IllegalStateException(privateMessage),
        )
        val loader = RecentBuildsLoader(fetchBuilds = { repo, _ -> throw errorByRepo.getValue(repo) })

        val result = loader.load(errorByRepo.keys.toList(), emptyList()).last()

        assertEquals(
            setOf(
                BuildLoadFailure("org/team/timeout", BuildLoadFailureKind.TIMEOUT),
                BuildLoadFailure("org/team/offline", BuildLoadFailureKind.NETWORK),
                BuildLoadFailure("org/team/invalid-response", BuildLoadFailureKind.RESPONSE),
                BuildLoadFailure("org/team/unexpected", BuildLoadFailureKind.UNKNOWN),
            ),
            result.failedRepositories.toSet(),
        )
        assertEquals(4, result.failedRepos)
        assertTrue(result.failedRepositories.all { it.statusCode == null })
        assertFalse(result.failedRepositories.toString().contains(privateMessage))
    }

    @Test
    fun targetedRetryOnlyRequestsCurrentSelectedRepositoriesAndKeepsHealthyRecords() = runBlocking {
        val requested = mutableListOf<String>()
        val healthy = build("org/healthy", "healthy")
        val loader = RecentBuildsLoader(fetchBuilds = { repo, _ ->
            requested += repo
            listOf(build(repo, "retried"))
        })

        val snapshots = loader.load(
            repoPaths = listOf("org/healthy", "org/failed"),
            previousBuilds = listOf(healthy, build("org/failed", "old"), build("org/removed", "removed")),
            refreshRepoPaths = listOf("org/failed", "org/failed", "org/removed", " "),
        ).toList()

        assertEquals(listOf("org/failed"), requested)
        assertTrue(snapshots.all { it.totalRepos == 1 })
        assertEquals(0, snapshots.first().completedRepos)
        assertEquals(1, snapshots.last().completedRepos)
        assertEquals(setOf(healthy, build("org/failed", "retried")), snapshots.last().builds.toSet())
        assertEquals(0, snapshots.last().failedRepos)
    }

    @Test
    fun targetedRetryWithEmptySuccessClearsOnlyTheRequestedRepositoriesRecords() = runBlocking {
        val healthy = build("org/healthy", "keep")
        val loader = RecentBuildsLoader(fetchBuilds = { _, _ -> emptyList() })

        val result = loader.load(
            repoPaths = listOf("org/healthy", "org/empty"),
            previousBuilds = listOf(healthy, build("org/empty", "remove")),
            refreshRepoPaths = listOf("org/empty"),
        ).last()

        assertEquals(listOf(healthy), result.builds)
        assertEquals(1, result.completedRepos)
        assertEquals(1, result.totalRepos)
        assertTrue(result.failedRepositories.isEmpty())
    }

    @Test
    fun successfulRetryStartsWithNoOldFailuresAndReplacesOnlyFailedRepositories() = runBlocking {
        var recovered = false
        val requested = mutableListOf<String>()
        val loader = RecentBuildsLoader(fetchBuilds = { repo, _ ->
            requested += repo
            if (repo == "org/failed" && !recovered) throw IOException("offline")
            listOf(build(repo, "current"))
        })
        val first = loader.load(listOf("org/healthy", "org/failed"), emptyList()).last()
        assertEquals(1, first.failedRepos)

        recovered = true
        requested.clear()
        val retried = loader.load(
            repoPaths = listOf("org/healthy", "org/failed"),
            previousBuilds = first.builds,
            refreshRepoPaths = first.failedRepositories.map { it.repoPath },
        ).toList()

        assertEquals(listOf("org/failed"), requested)
        assertTrue(retried.all { it.failedRepos == 0 && it.failedRepositories.isEmpty() })
        assertEquals(setOf("org/healthy", "org/failed"), retried.last().builds.map { it.displayRepoPath }.toSet())
        assertEquals(1, retried.last().completedRepos)
        assertEquals(1, retried.last().totalRepos)
    }

    @Test
    fun anEmptyRetrySelectionPreservesCurrentRepositoryRecordsWithoutRequests() = runBlocking {
        var requests = 0
        val healthy = build("org/healthy", "keep")
        val loader = RecentBuildsLoader(fetchBuilds = { _, _ ->
            requests++
            emptyList()
        })

        val snapshots = loader.load(
            repoPaths = listOf("org/healthy"),
            previousBuilds = listOf(healthy),
            refreshRepoPaths = emptyList(),
        ).toList()

        assertEquals(0, requests)
        assertEquals(1, snapshots.size)
        assertEquals(listOf(healthy), snapshots.single().builds)
        assertEquals(0, snapshots.single().completedRepos)
        assertEquals(0, snapshots.single().totalRepos)
        assertEquals(0, snapshots.single().failedRepos)
    }

    @Test
    fun concurrentSnapshotsAlwaysReportTheSameFailureCountAsTheirRepositoryDetails() = runBlocking {
        withTimeout(5_000) {
            val release = CompletableDeferred<Unit>()
            val allStarted = CompletableDeferred<Unit>()
            var started = 0
            val loader = RecentBuildsLoader(fetchBuilds = { repo, _ ->
                started++
                if (started == 4) allStarted.complete(Unit)
                release.await()
                if (repo.endsWith("healthy")) listOf(build(repo, "current")) else throw IOException("offline")
            })
            val loading = async {
                loader.load(listOf("org/a", "org/b", "org/c", "org/healthy"), emptyList()).toList()
            }

            allStarted.await()
            release.complete(Unit)
            val snapshots = loading.await()

            assertEquals(listOf(0, 1, 2, 3, 4), snapshots.map { it.completedRepos })
            assertTrue(snapshots.all { it.failedRepos == it.failedRepositories.size })
            assertTrue(snapshots.all { it.failedRepos <= it.completedRepos && it.totalRepos == 4 })
            assertEquals(3, snapshots.last().failedRepos)
            assertEquals(setOf("org/a", "org/b", "org/c"), snapshots.last().failedRepositories.map { it.repoPath }.toSet())
        }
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
            assertTrue(snapshots.all { it.completedRepos == 0 && it.failedRepos == 0 && it.failedRepositories.isEmpty() })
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
