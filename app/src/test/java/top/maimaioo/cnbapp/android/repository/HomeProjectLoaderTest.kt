package top.maimaioo.cnbapp.android.repository

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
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
import top.maimaioo.cnbapp.android.data.model.PullRequest
import top.maimaioo.cnbapp.android.data.model.Issue
import top.maimaioo.cnbapp.android.data.model.Repo
import top.maimaioo.cnbapp.android.network.CNBApiService

class HomeProjectLoaderTest {
    private val pinned = Repo(path = "team/app")
    private fun repository(respond: (HttpUrl) -> Pair<Int, String>): CNBApiRepository {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val (code, body) = respond(chain.request().url)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        return CNBApiRepository(Retrofit.Builder().baseUrl("https://api.cnb.cool/").client(client)
            .addConverterFactory(Json { ignoreUnknownKeys = true }.asConverterFactory("application/json".toMediaType()))
            .build().create(CNBApiService::class.java))
    }

    @Test fun knownSecretDoesNotRequestAnyNativeInterface() = runBlocking {
        val repo = repository { error("Secret 不能请求接口") }
        val result = HomeProjectLoader(repo).load(pinned.copy(visibilityLevel = "Secret")).toList().single()
        assertTrue(result.repo.isSecretRepository)
        assertFalse(result.loading)
    }

    @Test fun newlySecretAndRevokedAccessCannotExposeSummaries() = runBlocking {
        for (response in listOf(200 to """{"path":"team/app","visibility_level":"Secret"}""", 403 to "{}")) {
            val requests = CopyOnWriteArrayList<HttpUrl>()
            val repo = repository { requests += it; response }
            val result = HomeProjectLoader(repo).load(pinned).toList().last()
            assertEquals(listOf("/team/app"), requests.map { it.encodedPath })
            assertNull(result.build.value)
            assertNull(result.issues.value)
            assertNull(result.pulls.value)
            if (response.first == 403) assertNotNull(result.error) else assertTrue(result.repo.isSecretRepository)
        }
    }

    @Test fun collaborationResultsAppearWhileBuildIsStillLoadingAndFailuresAreIndependent() = runBlocking {
        val releaseBuild = CountDownLatch(1)
        val requests = CopyOnWriteArrayList<HttpUrl>()
        val repo = repository { url ->
            requests += url
            when {
                url.encodedPath.endsWith("/pulls") -> 200 to """[{"number":"9","state":"open"}]"""
                url.encodedPath.endsWith("/issues") -> 200 to """[{"number":"8","state":"open"}]"""
                url.encodedPath.contains("/build/") -> {
                    check(releaseBuild.await(5, TimeUnit.SECONDS)); 503 to "{}"
                }
                else -> 200 to """{"path":"team/app","name":"App","visibility_level":"Private"}"""
            }
        }
        var sawIndependentSummaries = false
        val states = mutableListOf<HomeProjectState>()
        try {
            HomeProjectLoader(repo).load(pinned).collect { state ->
                states += state
                if (state.pulls.value != null && state.issues.value != null && state.build.loading) {
                    sawIndependentSummaries = true
                    releaseBuild.countDown()
                }
            }
        } finally { releaseBuild.countDown() }
        assertEquals(1, states.last().pulls.value!!.size)
        assertEquals(1, states.last().issues.value!!.size)
        assertNotNull(states.last().build.error)
        assertTrue(sawIndependentSummaries)
        assertTrue(requests.filter { it.encodedPath.endsWith("/pulls") }.all { it.queryParameter("state") == "open" })
        assertTrue(requests.filter { it.encodedPath.contains("/build/") }.all { it.queryParameter("page_size") == "1" })
        val issueRequests = requests.filter { it.encodedPath.endsWith("/issues") }
        assertEquals(1, issueRequests.size)
        assertEquals("open", issueRequests.single().queryParameter("state"))
        assertEquals("1", issueRequests.single().queryParameter("page"))
        assertEquals("20", issueRequests.single().queryParameter("page_size"))
    }

    @Test fun issueFailureDoesNotHideOtherSummariesAndRetryUsesSharedCacheUnlessForced() = runBlocking {
        val requests = CopyOnWriteArrayList<HttpUrl>()
        var issueFails = true
        val repo = repository { url ->
            requests += url
            when {
                url.encodedPath.endsWith("/issues") -> if (issueFails) 503 to "{}" else 200 to "[]"
                url.encodedPath.endsWith("/pulls") -> 200 to "[]"
                url.encodedPath.contains("/build/") -> 200 to """{"data":[],"total":0}"""
                else -> 200 to """{"path":"team/app","visibility_level":"Private"}"""
            }
        }
        val loader = HomeProjectLoader(repo)
        val failed = loader.load(pinned).toList().last()
        assertNotNull(failed.issues.error)
        assertNull(failed.build.error)
        assertEquals(emptyList<PullRequest>(), failed.pulls.value)
        issueFails = false
        assertEquals(emptyList<Issue>(), loader.load(pinned).toList().last().issues.value)
        loader.load(pinned).toList()
        assertEquals(2, requests.count { it.encodedPath.endsWith("/issues") })
        loader.load(pinned, force = true).toList()
        assertEquals(3, requests.count { it.encodedPath.endsWith("/issues") })
    }

    @Test fun summaryNeverPresentsAFullPageAsAnExactGlobalCount() {
        assertEquals("暂无开放 PR", homePullLabel(emptyList()))
        assertEquals("1 个开放 PR", homePullLabel(listOf(PullRequest(number = "1"))))
        assertEquals("20+ 个开放 PR", homePullLabel(List(20) { PullRequest(number = "$it") }))
        assertEquals("暂无开放 Issue", homeIssueLabel(emptyList()))
        assertEquals("1 个开放 Issue", homeIssueLabel(listOf(Issue(number = "1"))))
        assertEquals("20+ 个开放 Issue", homeIssueLabel(List(20) { Issue(number = "$it") }))
    }

    @Test fun organizationsReadEveryPageAndDeduplicatePaths() = runBlocking {
        val pages = mutableListOf<String?>()
        val repo = repository { url ->
            pages += url.queryParameter("page")
            200 to when (url.queryParameter("page")) {
                "1" -> """[{"path":"team-one","name":"One"}]"""
                "2" -> """[{"path":"team-two","name":"Two"}]"""
                else -> "[]"
            }
        }
        assertEquals(listOf("team-one", "team-two"), repo.getMyGroups().map { it.path })
        assertEquals(listOf("1", "2", "3"), pages)
    }
}
