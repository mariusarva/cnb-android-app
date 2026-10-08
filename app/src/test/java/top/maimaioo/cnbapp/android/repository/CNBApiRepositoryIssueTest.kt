package top.maimaioo.cnbapp.android.repository

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import top.maimaioo.cnbapp.android.data.model.listIdentity
import top.maimaioo.cnbapp.android.network.CNBApiService
import java.util.concurrent.ConcurrentHashMap

class CNBApiRepositoryIssueTest {

    @Test
    fun sharedIssueRemainsInAssignedAndCreatedCategories() = runBlocking {
        val filters = ConcurrentHashMap.newKeySet<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                filters += request.url.queryParameter("filter").orEmpty()
                val body = """
                    [{"id":1,"number":"1","title":"Shared","state":"open","repo":{"path":"group/a"}}]
                """
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody(JSON_MEDIA_TYPE))
                    .build()
            }
            .build()
        val service = Retrofit.Builder()
            .baseUrl("https://api.cnb.cool/")
            .client(client)
            .addConverterFactory(Json { ignoreUnknownKeys = true }.asConverterFactory(JSON_MEDIA_TYPE))
            .build()
            .create(CNBApiService::class.java)
        val repository = CNBApiRepository(service)

        val assigned = repository.getMyAssignedIssues(state = "open")
        val created = repository.getMyCreatedIssues(state = "open")

        assertEquals(setOf("assigned", "created"), filters)
        assertEquals(listOf("group/a#1"), assigned.map { it.listIdentity })
        assertEquals(listOf("group/a#1"), created.map { it.listIdentity })
    }

    @Test
    fun myIssuesCombinesAssignedAndCreatedDeduplicatesAndSortsAcrossRepositories() = runBlocking {
        val filters = ConcurrentHashMap.newKeySet<String>()
        val states = ConcurrentHashMap.newKeySet<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val filter = request.url.queryParameter("filter").orEmpty()
                filters += filter
                states += request.url.queryParameter("state").orEmpty()
                val body = when (filter) {
                    "assigned" -> """
                        [
                          {"id":1,"number":"1","title":"Shared","state":"open","created_at":"2026-01-01T00:00:00Z","repo":{"path":"group/a"}},
                          {"id":2,"number":"1","title":"Other repository","state":"open","created_at":"2026-03-01T00:00:00Z","repo":{"path":"group/b"}}
                        ]
                    """
                    "created" -> """
                        [
                          {"id":1,"number":"1","title":"Duplicate","state":"open","created_at":"2026-01-01T00:00:00Z","repo":{"path":"group/a"}},
                          {"id":3,"number":"2","title":"Created","state":"open","created_at":"2026-02-01T00:00:00Z","repo":{"path":"group/a"}}
                        ]
                    """
                    else -> "[]"
                }
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody(JSON_MEDIA_TYPE))
                    .build()
            }
            .build()
        val service = Retrofit.Builder()
            .baseUrl("https://api.cnb.cool/")
            .client(client)
            .addConverterFactory(Json { ignoreUnknownKeys = true }.asConverterFactory(JSON_MEDIA_TYPE))
            .build()
            .create(CNBApiService::class.java)

        val issues = CNBApiRepository(service).getMyIssues(state = "open")

        assertEquals(setOf("assigned", "created"), filters)
        assertEquals(setOf("open"), states)
        assertEquals(listOf("group/b#1", "group/a#2", "group/a#1"), issues.map { it.listIdentity })
        assertEquals("Shared", issues.last().title)
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
