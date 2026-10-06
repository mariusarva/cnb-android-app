package top.maimaioo.cnbapp.android.repository

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import top.maimaioo.cnbapp.android.network.CNBApiService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class CNBApiRepositoryBuildTest {

    @Test
    fun recentBuildsRequestsOnlyTheFirstPageAtRequestedLimit() = runBlocking {
        var requestUrl: String? = null
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestUrl = chain.request().url.toString()
                jsonResponse(chain, """{"total":101,"data":[{"sn":"build-1","title":"Recent"}]}""")
            }
            .build()

        val builds = repository(client).getRecentBuilds("org/repo", limit = 100)

        assertEquals("Recent", builds.single().displayTitle)
        assertEquals("https://api.cnb.cool/org/repo/-/build/logs?page=1&page_size=100", requestUrl)
    }

    @Test
    fun recentBuildSummaryIsImmediatelyAvailableAndDetailsOnlyRequestStatus() = runBlocking {
        val requestUrls = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestUrls += chain.request().url.toString()
                if (chain.request().url.encodedPath.contains("/build/status/")) {
                    jsonResponse(chain, """{"status":"running","pipelinesStatus":{}}""")
                } else {
                    jsonResponse(chain, """{"total":1,"data":[{"sn":"build-1","title":"Cached summary","status":"running"}]}""")
                }
            }
            .build()
        val repository = repository(client)

        val summary = repository.getRecentBuilds("org/repo", limit = 100).single()
        assertEquals(summary, repository.getCachedBuild("org/repo", "build-1"))

        val details = repository.getBuildDetails("org/repo", "build-1")

        assertEquals("Cached summary", details.displayTitle)
        assertEquals(2, requestUrls.size)
        assertEquals(1, requestUrls.count { it.contains("/-/build/logs?") })
        assertEquals(1, requestUrls.count { it.contains("/-/build/status/build-1") })
    }

    @Test
    fun buildDetailsRequestsHistoryAndStatusConcurrently() = runBlocking {
        val requestsEntered = CountDownLatch(2)
        val activeRequests = AtomicInteger(0)
        val maxConcurrentRequests = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val active = activeRequests.incrementAndGet()
                maxConcurrentRequests.updateAndGet { maxOf(it, active) }
                requestsEntered.countDown()
                requestsEntered.await(1, TimeUnit.SECONDS)

                val body = if (chain.request().url.encodedPath.contains("/build/status/")) {
                    """{"status":"running","pipelinesStatus":{}}"""
                } else {
                    """{"total":1,"data":[{"sn":"build-1","title":"Android Debug","status":"success"}]}"""
                }
                try {
                    jsonResponse(chain, body)
                } finally {
                    activeRequests.decrementAndGet()
                }
            }
            .build()

        val build = repository(client).getBuildDetails("org/repo", "build-1")

        assertTrue("History and status requests did not overlap", maxConcurrentRequests.get() > 1)
        assertEquals("Android Debug", build.displayTitle)
        assertEquals("running", build.status)
    }

    @Test
    fun terminalBuildDetailsAreReusedUntilTheBuildCacheIsCleared() = runBlocking {
        val requestCount = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestCount.incrementAndGet()
                val body = if (chain.request().url.encodedPath.contains("/build/status/")) {
                    """{"status":"success","pipelinesStatus":{}}"""
                } else {
                    """{"total":1,"data":[{"sn":"build-1","title":"Android Debug","status":"success"}]}"""
                }
                jsonResponse(chain, body)
            }
            .build()
        val repository = repository(client)

        repository.getBuildDetails("org/repo", "build-1")
        repository.getBuildDetails("org/repo", "build-1")

        assertEquals(2, requestCount.get())
        repository.clearBuildCache()
        repository.getBuildDetails("org/repo", "build-1")
        assertEquals(4, requestCount.get())
    }

    @Test
    fun statusFailureDoesNotPermanentlyCacheTerminalBuildDetails() = runBlocking {
        val requestCount = AtomicInteger(0)
        val statusCount = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestCount.incrementAndGet()
                if (chain.request().url.encodedPath.contains("/build/status/")) {
                    if (statusCount.incrementAndGet() == 1) {
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(500)
                            .message("Server Error")
                            .body("{}".toResponseBody(JSON_MEDIA_TYPE))
                            .build()
                    } else {
                        jsonResponse(chain, """{"status":"success","pipelinesStatus":{}}""")
                    }
                } else {
                    jsonResponse(chain, """{"total":1,"data":[{"sn":"build-1","title":"Terminal","status":"success"}]}""")
                }
            }
            .build()
        val repository = repository(client)

        val first = repository.getBuildDetails("org/repo", "build-1")
        assertNull(repository.getCachedBuild("org/repo", "build-1"))
        val second = repository.getBuildDetails("org/repo", "build-1")

        assertEquals("Terminal", first.displayTitle)
        assertEquals("success", second.status)
        assertEquals(4, requestCount.get())
        assertEquals(2, statusCount.get())
    }

    @Test
    fun forceRefreshBypassesTerminalBuildDetailsCache() = runBlocking {
        val requestCount = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestCount.incrementAndGet()
                val body = if (chain.request().url.encodedPath.contains("/build/status/")) {
                    """{"status":"success","pipelinesStatus":{}}"""
                } else {
                    """{"total":1,"data":[{"sn":"build-1","title":"Terminal","status":"success"}]}"""
                }
                jsonResponse(chain, body)
            }
            .build()
        val repository = repository(client)

        repository.getBuildDetails("org/repo", "build-1")
        repository.getBuildDetails("org/repo", "build-1", forceRefresh = true)

        assertEquals(4, requestCount.get())
    }

    @Test
    fun terminalStageLogsAreReusedByBuildAndStageIdentity() = runBlocking {
        val requestCount = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestCount.incrementAndGet()
                jsonResponse(chain, """{"status":"success","content":["BUILD SUCCESSFUL"]}""")
            }
            .build()
        val repository = repository(client)

        val first = repository.getBuildStageLog("org/repo", "build-1", "pipeline-1", "stage-1")
        val second = repository.getBuildStageLog("org/repo", "build-1", "pipeline-1", "stage-1")

        assertEquals(first, second)
        assertEquals(1, requestCount.get())
    }

    @Test
    fun clearingBuildCachePreventsInFlightStageLogFromRefillingCache() = runBlocking {
        val requestEntered = CountDownLatch(1)
        val releaseRequest = CountDownLatch(1)
        val requestCount = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestCount.incrementAndGet()
                requestEntered.countDown()
                releaseRequest.await(2, TimeUnit.SECONDS)
                jsonResponse(chain, """{"status":"success","content":["BUILD SUCCESSFUL"]}""")
            }
            .build()
        val repository = repository(client)

        val firstRequest = async(Dispatchers.IO) {
            repository.getBuildStageLog("org/repo", "build-1", "pipeline-1", "stage-1")
        }
        assertTrue(requestEntered.await(1, TimeUnit.SECONDS))
        repository.clearBuildCache()
        releaseRequest.countDown()
        firstRequest.await()

        repository.getBuildStageLog("org/repo", "build-1", "pipeline-1", "stage-1")

        assertEquals(2, requestCount.get())
    }

    @Test
    fun repositoryStageLogUsesTheOfficialSnPipelineAndStagePath() = runBlocking {
        var requestUrl: String? = null
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestUrl = chain.request().url.toString()
                jsonResponse(chain, """{"status":"success","content":["line"]}""")
            }
            .build()

        repository(client).getBuildStageLog(
            "org/team/repo",
            "build-1",
            "pipeline-1",
            "stage-1",
        )

        assertEquals(
            "https://api.cnb.cool/org/team/repo/-/build/logs/stage/build-1/pipeline-1/stage-1",
            requestUrl,
        )
    }

    private fun repository(client: OkHttpClient): CNBApiRepository {
        val json = Json { ignoreUnknownKeys = true }
        val service = Retrofit.Builder()
            .baseUrl("https://api.cnb.cool/")
            .client(client)
            .addConverterFactory(json.asConverterFactory(JSON_MEDIA_TYPE))
            .build()
            .create(CNBApiService::class.java)
        return CNBApiRepository(service)
    }

    private fun jsonResponse(chain: okhttp3.Interceptor.Chain, body: String): Response =
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(body.toResponseBody(JSON_MEDIA_TYPE))
            .build()

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
