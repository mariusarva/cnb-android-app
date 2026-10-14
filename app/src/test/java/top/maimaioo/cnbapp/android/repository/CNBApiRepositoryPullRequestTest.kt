package top.maimaioo.cnbapp.android.repository

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import retrofit2.HttpException
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import top.maimaioo.cnbapp.android.data.model.PullRequest
import top.maimaioo.cnbapp.android.data.model.Repo
import top.maimaioo.cnbapp.android.data.model.RepoInfo
import top.maimaioo.cnbapp.android.data.model.targetRepoPath
import top.maimaioo.cnbapp.android.network.CNBApiService
import top.maimaioo.cnbapp.android.ui.viewmodel.PullRequestListItem

class CNBApiRepositoryPullRequestTest {
    @Test
    fun dateRangeIsSentToServerAndHasSeparatePersistentPageIdentity(): Unit = runBlocking {
        val requests = CopyOnWriteArrayList<HttpUrl>()
        val store = MemoryPullStore(emptyList())
        val repository = fixtureRepository(store) { request ->
            requests += request
            200 to "[]"
        }
        repository.getPulls("org/repo", "all", authors = "me", updatedTimeBegin = "2026-07-14")
        repository.getPulls("org/repo", "all", authors = "me", updatedTimeBegin = "2026-07-14")
        assertEquals(1, requests.size)
        repository.getPulls("org/repo", "all", authors = "me", updatedTimeBegin = "2026-04-14")
        repository.getPulls("org/repo", "all", authors = "me")
        assertEquals(listOf("2026-07-14", "2026-04-14", null), requests.map { it.queryParameter("updated_time_begin") })
        assertEquals(setOf("2026-07-14", "2026-04-14", null), store.pages.keys.map { it.updatedTimeBegin }.toSet())
        val restored = fixtureRepository(store) { error("有效磁盘页不应重复请求") }
        restored.getPulls("org/repo", "all", authors = "me", updatedTimeBegin = "2026-07-14")
    }

    @Test
    fun concurrent404PausesBothScopesButHealthyRepositoryStillLoads() = runBlocking {
        val paths = CopyOnWriteArrayList<String>()
        val repository = fixtureRepository { request ->
            paths += request.encodedPath
            if (request.encodedPath == "/old/upstream/-/pulls") 404 to "{}" else 200 to "[]"
        }
        val author = async { runCatching { repository.getPulls("old/upstream", "all", authors = "me") } }
        val assignee = async { runCatching { repository.getPulls("old/upstream", "all", assignees = "me") } }
        val failures = listOf(author.await().exceptionOrNull(), assignee.await().exceptionOrNull())
        assertTrue(failures.all { it is PullRequestRepositoryUnavailableException })
        assertTrue(failures.all { (it as PullRequestRepositoryUnavailableException).requestId == "fixture-request" })
        assertEquals("同仓库只实际请求一次", 1, paths.size)
        repository.getPulls("healthy/project", "all", authors = "me")
        assertEquals(listOf("/old/upstream/-/pulls", "/healthy/project/-/pulls"), paths.toList())
        assertTrue(repository.getCachedPullPages().keys.none { it.repoPath == "old/upstream" })
    }

    @Test
    fun explicitDirectoryRefreshUsesNewServerPathAndAllowsRecheckingOldPath(): Unit = runBlocking {
        var upstream = "old/upstream"
        var oldStatus = 404
        val repository = fixtureRepository { request ->
            when {
                request.encodedPath == "/user" -> 200 to """{"username":"me"}"""
                request.encodedPath == "/user/repos" && request.queryParameter("page") == "1" ->
                    200 to """[{"id":1,"path":"my/fork","forked_from_repo":{"path":"$upstream"}}]"""
                request.encodedPath == "/old/upstream/-/pulls" -> oldStatus to "[]"
                else -> 200 to "[]"
            }
        }
        assertEquals(listOf("my/fork", "old/upstream"), repository.getPullRequestRepoPaths())
        assertTrue(runCatching { repository.getPulls("old/upstream", "all", authors = "me") }
            .exceptionOrNull() is PullRequestRepositoryUnavailableException)
        upstream = "new/verified-path"
        assertEquals(listOf("my/fork", "old/upstream"), repository.getPullRequestRepoPaths())
        assertEquals(listOf("my/fork", "new/verified-path"), repository.getPullRequestRepoPaths(true))
        repository.getPulls("new/verified-path", "all", authors = "me")
        oldStatus = 200
        repository.getPulls("old/upstream", "all", authors = "me")
    }

    @Test
    fun late404FromPreviousSessionCannotPauseNewAccount() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val repository = fixtureRepository {
            if (calls.incrementAndGet() == 1) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                404 to "{}"
            } else 200 to "[]"
        }
        val old = async {
            try {
                repository.getPulls("same/project", "all", authors = "old-user")
                false
            } catch (_: CancellationException) { true }
        }
        try {
            assertTrue(withContext(Dispatchers.IO) { entered.await(5, TimeUnit.SECONDS) })
            repository.clearSessionCache()
        } finally {
            release.countDown()
        }
        assertTrue("旧会话响应必须失效", old.await())
        repository.getPulls("same/project", "all", authors = "new-user")
        assertEquals(2, calls.get())
    }

    @Test
    fun allFirstPageReplacesOnlyMatchingLegacyStateCache() = runBlocking {
        val createdOpen = PullRequestPageKey("org/repo", "open", "me", null, 1, 20)
        val createdClosed = createdOpen.copy(state = "closed", page = 2)
        val assigned = createdOpen.copy(authors = null, assignees = "me")
        val store = MemoryPullStore(listOf(createdOpen, createdClosed, assigned))
        val repository = fixtureRepository(store) { 200 to "[]" }
        assertEquals(3, repository.restorePullListCache().size)
        repository.getPulls("org/repo", "all", authors = "me")
        assertEquals(setOf(assigned, createdOpen.copy(state = "all")), store.pages.keys)
        assertEquals(store.pages.keys, repository.getCachedPullPages().keys)
    }

    @Test
    fun forkUpstreamIsDiscoveredOutsideMyRepositoriesAndUsesTargetForCrossRepoPull() = runBlocking {
        val requests = CopyOnWriteArrayList<HttpUrl>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request.url
            val body = when {
                request.url.queryParameter("page") == "2" -> "[]"
                request.url.encodedPath == "/user" -> """{"username":"M.M"}"""
                request.url.encodedPath == "/user/repos" -> """
                    [{"id":1,"path":"my/fork","visibility_level":"Public","forked_from_repo":null}]
                """
                request.url.encodedPath == "/users/M.M/repos" -> """
                    [{"id":1,"path":"my/fork","visibility_level":"Public",
                      "forked_from_repo":{"path":"upstream/project","resource_id":2,"resource_type":2}}]
                """
                request.url.encodedPath == "/upstream/project/-/pulls" -> """
                    [{"number":"2","title":"Cross-repository PR","state":"open","author":{"username":"M.M"},
                      "repo":{"id":"2","path":"upstream/project"},
                      "base":{"ref":"refs/heads/main","repo":{"path":"upstream/project"}},
                      "head":{"ref":"refs/heads/feature","repo":{"path":"my/fork"}}}]
                """
                else -> error("不应请求额外的仓库详情或目录：${request.url.encodedPath}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody(JSON_MEDIA_TYPE)).build()
        }.build()
        val repository = CNBApiRepository(Retrofit.Builder()
            .baseUrl("https://api.example/").client(client)
            .addConverterFactory(json.asConverterFactory(JSON_MEDIA_TYPE))
            .build().create(CNBApiService::class.java))

        assertEquals(listOf("my/fork", "upstream/project"), repository.getPullRequestRepoPaths())
        val directoryRequestCount = requests.size
        assertEquals(listOf("my/fork", "upstream/project"), repository.getPullRequestRepoPaths())
        assertEquals("补入上游应复用账号仓库缓存", directoryRequestCount, requests.size)

        val pulls = repository.getPulls("upstream/project", state = "all", authors = "M.M")
        assertEquals("upstream/project#2", PullRequestListItem(pulls.single().targetRepoPath("my/fork"), pulls.single()).identity)
        assertEquals("my/fork", pulls.single().head?.repo?.path)
        val createdRequest = requests.last()
        assertEquals("M.M", createdRequest.queryParameter("authors"))
        assertNull(createdRequest.queryParameter("assignees"))
        assertEquals("all", createdRequest.queryParameter("state"))

        repository.getPulls("upstream/project", state = "all", assignees = "M.M")
        assertEquals("M.M", requests.last().queryParameter("assignees"))
        assertNull(requests.last().queryParameter("authors"))
    }

    @Test
    fun upstreamTargetsAreDeduplicatedAndKnownSecretRepositoriesStayExcluded() {
        val repos = listOf(
            Repo(path = "my/first", forkedFromRepo = RepoInfo(path = "upstream/project")),
            Repo(path = "my/second", forkedFromRepo = RepoInfo(path = "upstream/project")),
            Repo(path = "upstream/project"),
            Repo(path = "my/secret", visibilityLevel = "Secret", forkedFromRepo = RepoInfo(path = "hidden/upstream")),
            Repo(path = "my/visible", forkedFromRepo = RepoInfo(path = "known/secret")),
            Repo(path = "known/secret", visibilityLevel = "Secret"),
            Repo(path = "my/empty", forkedFromRepo = RepoInfo()),
        )
        val paths = pullRequestRepositoryPaths(repos)
        assertEquals(listOf("my/first", "upstream/project", "my/second", "my/visible", "my/empty"), paths)
        assertTrue(paths.none { it.isBlank() || it == "hidden/upstream" || it == "known/secret" })
    }

    @Test
    fun targetRepositoryFallsBackToBaseAndNeverUsesSourceFork() {
        val pull = json.decodeFromString<PullRequest>("""
            {"number":"2","repo":{"path":""},"base":{"repo":{"path":"upstream/project"}},
             "head":{"repo":{"path":"my/fork"}}}
        """)
        assertEquals("upstream/project", pull.targetRepoPath("queried/repo"))
        assertEquals("queried/repo", PullRequest(number = "2").targetRepoPath("queried/repo"))
    }

    @Test
    fun profileForkMetadataCanFillAnEmptyVisibleRepositorySummary() {
        val visible = Repo(id = 1L, path = "my/fork", visibilityLevel = "Public", forkedFromRepo = RepoInfo())
        val profile = Repo(id = 1L, path = "my/fork", forkedFromRepo = RepoInfo(path = "upstream/project"))
        val merged = mergeRepos(listOf(visible), listOf(profile))
        assertEquals("Public", merged.single().visibilityLevel)
        assertEquals(listOf("my/fork", "upstream/project"), pullRequestRepositoryPaths(merged))
    }

    @Test
    fun pullPagesUseExactFiltersAndDetailsReuseSuccessButNotListSummaries() = runBlocking {
        val requests = CopyOnWriteArrayList<HttpUrl>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request.url
            val body = when {
                request.url.encodedPath.endsWith("/files") -> """[{"filename":"README.md","patch":"+content"}]"""
                request.url.encodedPath.endsWith("/commits") || request.url.encodedPath.endsWith("/comments") -> "[]"
                request.url.encodedPath.endsWith("/pulls") -> """[{"number":"2","title":"summary","repo":{"path":"upstream/project"}}]"""
                else -> """{"number":"2","title":"detail","description":"full body"}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody(JSON_MEDIA_TYPE)).build()
        }.build()
        val repository = CNBApiRepository(Retrofit.Builder().baseUrl("https://api.example/").client(client)
            .addConverterFactory(json.asConverterFactory(JSON_MEDIA_TYPE)).build().create(CNBApiService::class.java))

        repository.getPulls("upstream/project", state = "open", authors = "me")
        repository.getPulls("upstream/project", state = "open", authors = "me")
        assertEquals(1, requests.size)
        assertEquals("summary", repository.getCachedPull("upstream/project", 2)?.title)
        assertNull(repository.getCachedPull("my/fork", 2))
        assertEquals("full body", repository.getPull("upstream/project", 2).description)
        repository.getPull("upstream/project", 2)
        assertEquals(2, requests.size)
        repository.getPull("upstream/project", 2, forceRefresh = true)
        assertEquals(3, requests.size)

        repository.getPulls("upstream/project", state = "open", assignees = "me")
        repository.getPulls("upstream/project", state = "closed", authors = "me")
        repository.getPulls("upstream/project", state = "open", authors = "me", page = 2)
        repository.getPulls("upstream/project", state = "open", authors = "me", pageSize = 100)
        repository.getPulls("another/project", state = "open", authors = "me")
        assertEquals(8, requests.size)
        assertEquals(6, repository.getCachedPullPages().size)

        repeat(2) {
            repository.getPullFiles("upstream/project", 2)
            repository.getPullCommits("upstream/project", 2)
            repository.getPullComments("upstream/project", 2)
        }
        assertEquals(12, requests.size)
        assertEquals("+content", repository.getCachedPullFiles("upstream/project", 2)?.single()?.patch)
        assertEquals(emptyList<Any>(), repository.getCachedPullCommits("upstream/project", 2))
        repository.clearSessionCache()
        assertTrue(repository.getCachedPullPages().isEmpty())
        assertNull(repository.getCachedPull("upstream/project", 2))
        assertNull(repository.getCachedPullFiles("upstream/project", 2))
        assertNull(repository.getCachedPullCommits("upstream/project", 2))
        repository.getPull("upstream/project", 2)
        assertEquals(13, requests.size)
    }

    @Test
    fun commitsReadAllPagesDeduplicateOverlapsAndCacheOnlyTheCompletedResult() = runBlocking {
        val pages = CopyOnWriteArrayList<Int>()
        var failSecondPage = true
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val page = checkNotNull(request.url.queryParameter("page")).toInt()
            assertEquals("100", request.url.queryParameter("page_size"))
            pages += page
            val failed = page == 2 && failSecondPage
            val body = when (page) {
                1 -> """[{"sha":"a"},{"sha":"b"}]"""
                2 -> """[{"sha":"b"},{"sha":"c"}]"""
                else -> "[]"
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(if (failed) 503 else 200).message("fixture")
                .body(body.toResponseBody(JSON_MEDIA_TYPE)).build()
        }.build()
        val repository = CNBApiRepository(Retrofit.Builder().baseUrl("https://api.example/").client(client)
            .addConverterFactory(json.asConverterFactory(JSON_MEDIA_TYPE)).build().create(CNBApiService::class.java))
        try {
            repository.getPullCommits("org/project", 2)
            fail("后续页失败不能当作完整提交列表")
        } catch (_: HttpException) { }
        assertNull(repository.getCachedPullCommits("org/project", 2))
        failSecondPage = false
        assertEquals(listOf("a", "b", "c"), repository.getPullCommits("org/project", 2).map { it.id })
        assertEquals(listOf(1, 2, 1, 2, 3), pages.toList())
        repository.getPullCommits("org/project", 2)
        assertEquals(5, pages.size)
    }

    @Test
    fun repeatedCommitPageIsAnErrorAndCannotBeCachedAsACompletedCount() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""[{"sha":"a"}]""".toResponseBody(JSON_MEDIA_TYPE)).build()
        }.build()
        val repository = CNBApiRepository(Retrofit.Builder().baseUrl("https://api.example/").client(client)
            .addConverterFactory(json.asConverterFactory(JSON_MEDIA_TYPE)).build().create(CNBApiService::class.java))
        try {
            repository.getPullCommits("org/project", 2)
            fail("重复页不能产生不完整统计")
        } catch (_: IllegalStateException) { }
        assertNull(repository.getCachedPullCommits("org/project", 2))
    }

    private fun fixtureRepository(
        store: RequestCacheStore<PullRequestPageKey, List<PullRequest>>? = null,
        response: (HttpUrl) -> Pair<Int, String>,
    ): CNBApiRepository {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val (status, body) = response(request.url)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("fixture")
                .header("X-Request-ID", "fixture-request").body(body.toResponseBody(JSON_MEDIA_TYPE)).build()
        }.build()
        return CNBApiRepository(Retrofit.Builder().baseUrl("https://api.example/").client(client)
            .addConverterFactory(json.asConverterFactory(JSON_MEDIA_TYPE)).build().create(CNBApiService::class.java),
            pullPageStore = store)
    }

    private class MemoryPullStore(keys: List<PullRequestPageKey>) : RequestCacheStore<PullRequestPageKey, List<PullRequest>> {
        val pages = keys.associateWith { key ->
            StoredRequestCacheEntry(key, listOf(PullRequest(number = "1", state = key.state.orEmpty())), System.currentTimeMillis())
        }.toMutableMap()
        override fun read() = pages.values.toList()
        override fun write(entry: StoredRequestCacheEntry<PullRequestPageKey, List<PullRequest>>) { pages[entry.key] = entry }
        override fun remove(key: PullRequestPageKey) { pages.remove(key) }
        override fun clear() { pages.clear() }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
