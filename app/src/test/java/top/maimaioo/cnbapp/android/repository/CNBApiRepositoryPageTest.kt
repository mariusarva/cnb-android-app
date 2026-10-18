package top.maimaioo.cnbapp.android.repository

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import top.maimaioo.cnbapp.android.network.CNBApiService

class CNBApiRepositoryPageTest {
    private fun repository(respond: (HttpUrl) -> String): CNBApiRepository {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(respond(chain.request().url).toResponseBody("application/json".toMediaType())).build()
        }.build()
        return CNBApiRepository(Retrofit.Builder().baseUrl("https://api.cnb.cool/").client(client)
            .addConverterFactory(Json { ignoreUnknownKeys = true }.asConverterFactory("application/json".toMediaType()))
            .build().create(CNBApiService::class.java))
    }

    @Test
    fun codeRequestsKeepTheSelectedRefForRootDirectoryAndFile(): Unit = runBlocking {
        val requests = CopyOnWriteArrayList<HttpUrl>()
        val repo = repository {
            requests += it
            if (it.encodedPath.endsWith("read%20me.txt")) {
                """{"type":"blob","content":"aGVsbG8=","encoding":"base64"}"""
            } else {
                """{"type":"tree","entries":[{"name":"read me.txt","path":"docs/read me.txt","type":"blob"}]}"""
            }
        }
        val ref = "feat/mobile + 中文"
        assertEquals(1, repo.getContents("org/team/repo", ref).size)
        assertEquals("docs/read me.txt", repo.getContents("org/team/repo", ref, "docs").single().path)
        assertEquals("hello", repo.getFileContent("org/team/repo", ref, "docs/read me.txt"))
        assertTrue(requests.all { it.queryParameter("ref") == ref })
        assertEquals(listOf("/org/team/repo/-/git/contents", "/org/team/repo/-/git/contents/docs",
            "/org/team/repo/-/git/contents/docs/read%20me.txt"), requests.map { it.encodedPath })
    }

    @Test
    fun imageRequestsKeepBranchNamesAndRawBytes(): Unit = runBlocking {
        val requests = CopyOnWriteArrayList<HttpUrl>()
        val repo = repository {
            requests += it
            """{"type":"blob","content":"iVBORwD/","encoding":"base64"}"""
        }
        for (ref in listOf("feat/图片 + mobile", "release/stable")) {
            val preview = repo.getFilePreview("org/team/repo", ref, "docs/test image.png")
                as top.maimaioo.cnbapp.android.data.model.RepositoryFile.Image
            assertArrayEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0, 0xff.toByte()), preview.bytes)
        }
        assertEquals(listOf("feat/图片 + mobile", "release/stable"), requests.map { it.queryParameter("ref") })
        assertTrue(requests.all { it.encodedPath.endsWith("/docs/test%20image.png") })
    }

    @Test
    fun binaryContentWithoutInlineDataFallsBackToRawAtTheSameRef(): Unit = runBlocking {
        val requests = CopyOnWriteArrayList<okhttp3.Request>()
        val bytes = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0, 0xff.toByte())
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val body = if (request.url.encodedPath.contains("/git/contents/"))
                """{"type":"blob","size":6,"encoding":"base64"}""".toResponseBody("application/json".toMediaType())
            else bytes.toResponseBody("image/png".toMediaType())
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture").body(body).build()
        }.build()
        val repo = CNBApiRepository(Retrofit.Builder().baseUrl("https://api.cnb.cool/").client(client)
            .addConverterFactory(Json { ignoreUnknownKeys = true }.asConverterFactory("application/json".toMediaType()))
            .build().create(CNBApiService::class.java))
        val ref = "feat/图片 + mobile"
        val preview = repo.getFilePreview("org/team/repo", ref, "docs/test image.png")
            as top.maimaioo.cnbapp.android.data.model.RepositoryFile.Image
        assertArrayEquals(bytes, preview.bytes)
        assertEquals(ref, requests.first().url.queryParameter("ref"))
        assertEquals("/org/team/repo/-/git/raw/$ref/docs/test image.png", requests.last().url.encodedPath.let {
            java.net.URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") })
        assertEquals("application/octet-stream", requests.last().header("Accept"))
        assertEquals("20971520", requests.last().url.queryParameter("max_in_byte"))
    }

    @Test
    fun emptyTreeDoesNotListItselfAsAChild(): Unit = runBlocking {
        val repo = repository { """{"type":"tree","name":"docs","path":"docs","entries":[]}""" }
        assertTrue(repo.getContents("org/repo", "main", "docs").isEmpty())
    }

    @Test
    fun emptyRepositoryDoesNotInventAFile(): Unit = runBlocking {
        val repo = repository { """{"type":"empty","name":"repo","path":""}""" }
        assertTrue(repo.getContents("org/repo").isEmpty())
    }

    @Test
    fun pagesUseOfficialParametersAndIsolateRepoStateAndRef(): Unit = runBlocking {
        val requests = CopyOnWriteArrayList<HttpUrl>()
        val repo = repository { requests += it; "[]" }
        repo.getBranches("org/team/repo", page = 2, pageSize = 30)
        repo.getBranches("org/team/repo", page = 2, pageSize = 30)
        repo.getTags("org/team/repo", page = 2, pageSize = 30)
        repo.getCommits("org/team/repo", ref = "feat/a + b", page = 2, pageSize = 30)
        repo.getCommits("org/team/repo", ref = "main", page = 2, pageSize = 30)
        repo.getIssues("org/team/repo", state = "open", page = 2, pageSize = 30)
        repo.getIssues("org/team/repo", state = "closed", page = 2, pageSize = 30)
        repo.getBranches("other/repo", page = 2, pageSize = 30)
        assertEquals(7, requests.size)
        assertTrue(requests.all { it.queryParameter("page") == "2" && it.queryParameter("page_size") == "30" })
        assertEquals("/org/team/repo/-/git/branches", requests[0].encodedPath)
        assertEquals("/org/team/repo/-/git/tags", requests[1].encodedPath)
        assertEquals("feat/a + b", requests[2].queryParameter("sha"))
        assertEquals(listOf("open", "closed"), requests.slice(4..5).map { it.queryParameter("state") })
    }

    @Test
    fun commitPaginationAndRefreshRemainScopedToTheSelectedBranch(): Unit = runBlocking {
        val requests = CopyOnWriteArrayList<HttpUrl>()
        val repo = repository { requests += it; "[]" }
        val ref = "feat/mobile + 中文"
        repo.getCommits("org/repo", ref = "main", page = 2)
        repo.getCommits("org/repo", ref = ref, page = 2)
        repo.getCommits("org/repo", ref = ref, forceRefresh = true)
        repo.getCommits("org/repo", ref = ref, page = 2)
        repo.getCommits("org/repo", ref = "main", page = 2)
        assertEquals(listOf("main", ref, ref, ref), requests.map { it.queryParameter("sha") })
        assertEquals(listOf("2", "2", "1", "2"), requests.map { it.queryParameter("page") })
    }

    @Test
    fun defaultBranchUsesOfficialHeadAndSharesCacheUntilRefreshOrAccountChange(): Unit = runBlocking {
        val requests = CopyOnWriteArrayList<HttpUrl>()
        val repo = repository {
            requests += it
            if (it.encodedPath.endsWith("/-/git/head")) """{"name":"release/稳定 + Android","protected":true}"""
            else """{"path":"org/team/repo","visibility_level":"Public"}"""
        }
        assertEquals("release/稳定 + Android", repo.getDefaultBranch("org/team/repo"))
        assertEquals("/org/team/repo/-/git/head", requests.last().encodedPath)
        assertEquals("release/稳定 + Android", repo.getCachedDefaultBranch("org/team/repo"))
        repo.getDefaultBranch("org/team/repo")
        assertEquals(2, requests.size)
        repo.getDefaultBranch("other/repo")
        assertEquals(4, requests.size)
        repo.getDefaultBranch("org/team/repo", forceRefresh = true)
        assertEquals(5, requests.size)
        repo.clearSessionCache()
        assertNull(repo.getCachedDefaultBranch("org/team/repo"))
        repo.getDefaultBranch("org/team/repo")
        assertEquals(7, requests.size)
    }

    @Test
    fun defaultBranchSkipsHeadForSecretAndUsesKnownMetadataWithoutGuessing(): Unit = runBlocking {
        val requests = CopyOnWriteArrayList<HttpUrl>()
        val repo = repository {
            requests += it
            when (it.encodedPath) {
                "/org/secret" -> """{"path":"org/secret","visibility_level":"Secret"}"""
                "/org/known" -> """{"path":"org/known","default_branch":"develop"}"""
                "/org/empty/-/git/head" -> """{"name":""}"""
                else -> """{"path":"org/empty","default_branch":" "}"""
            }
        }
        assertNull(repo.getDefaultBranch("org/secret"))
        assertEquals("develop", repo.getDefaultBranch("org/known"))
        assertNull(repo.getDefaultBranch("org/empty"))
        assertNull(repo.getCachedDefaultBranch("org/empty"))
        assertEquals(1, requests.count { it.encodedPath.endsWith("/-/git/head") })
    }

    @Test
    fun lateHeadFromOldAccountCannotRestoreDefaultBranchCache(): Unit = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val repo = repository {
            if (it.encodedPath.endsWith("/-/git/head")) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                """{"name":"private-branch"}"""
            } else """{"path":"org/private","visibility_level":"Private"}"""
        }
        val result = async(Dispatchers.IO) { runCatching { repo.getDefaultBranch("org/private") } }
        assertTrue(withContext(Dispatchers.IO) { entered.await(5, TimeUnit.SECONDS) })
        repo.clearSessionCache()
        release.countDown()
        assertTrue(result.await().exceptionOrNull() is CancellationException)
        assertNull(repo.getCachedDefaultBranch("org/private"))
    }

    @Test
    fun firstPageRefreshInvalidatesOldFollowingPagesWithoutEvictingOtherRepos(): Unit = runBlocking {
        val requests = CopyOnWriteArrayList<HttpUrl>()
        val repo = repository { requests += it; "[]" }
        repo.getBranches("org/repo", page = 2)
        repo.getBranches("other/repo", page = 2)
        repo.getBranches("org/repo", forceRefresh = true)
        repo.getBranches("org/repo", page = 2)
        repo.getBranches("other/repo", page = 2)
        assertEquals(4, requests.size)
        assertEquals(listOf("2", "2", "1", "2"), requests.map { it.queryParameter("page") })
    }

    @Test
    fun overviewCachesAndExplicitlyRefreshesAndSessionClearInvalidatesAllContent(): Unit = runBlocking {
        val requests = CopyOnWriteArrayList<HttpUrl>()
        val repo = repository {
            requests += it
            if (it.encodedPath.endsWith("/-/git/tags")) "[]" else """{"path":"org/repo","name":"repository"}"""
        }
        repo.getRepo("org/repo")
        assertNotNull(repo.getCachedRepo("org/repo"))
        repo.getRepo("org/repo")
        assertEquals(1, requests.size)
        repo.getRepo("org/repo", forceRefresh = true)
        repo.getTags("org/repo")
        repo.clearSessionCache()
        assertNull(repo.getCachedRepo("org/repo"))
        repo.getRepo("org/repo")
        repo.getTags("org/repo")
        assertEquals(5, requests.size)
    }

    @Test
    fun oldAccountOverviewCannotRepopulateCacheAfterSessionClear(): Unit = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val repo = repository {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            """{"path":"org/private","name":"private"}"""
        }
        val result = async(Dispatchers.IO) { runCatching { repo.getRepo("org/private") } }
        assertTrue(withContext(Dispatchers.IO) { entered.await(5, TimeUnit.SECONDS) })
        repo.clearSessionCache()
        release.countDown()
        assertTrue(result.await().exceptionOrNull() is CancellationException)
        assertNull(repo.getCachedRepo("org/private"))
    }
}
