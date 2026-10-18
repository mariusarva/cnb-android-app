package top.maimaioo.cnbapp.android.network

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import top.maimaioo.cnbapp.android.utils.CollaborationWriteAvailability
import top.maimaioo.cnbapp.android.utils.IssueManagementAvailability

/** 仅由拦截器模拟响应，验证官方请求契约与当前只读边界，不访问真实写接口。 */
class CollaborationWriteApiTest {
    @Test
    fun issueCreationUsesBodyAndOmitsUnsetFields() = runBlocking {
        val fixture = Fixture { """{"number":"31","title":"问题","body":"详情"}""" }
        val created = fixture.service.createIssue("org/team/repo", CreateIssueRequest("问题", "详情"))
        assertEquals("31", created.number)
        assertEquals("详情", created.body)
        assertRequest(fixture.requests.single(), "POST", "/org/team/repo/-/issues",
            """{"title":"问题","body":"详情"}""")

        fixture.service.createIssue("org/team/repo", CreateIssueRequest("仅标题"))
        assertRequest(fixture.requests.last(), "POST", "/org/team/repo/-/issues", """{"title":"仅标题"}""")
    }

    @Test
    fun issueClosingPatchesStateAndReasonTogether() = runBlocking {
        val fixture = Fixture { request -> """{"number":"31",${request.body.removePrefix("{")}""" }
        for (reason in IssueCloseReason.entries) {
            val closed = fixture.service.updateIssue("org/team/repo", 31,
                UpdateIssueRequest(state = "closed", stateReason = reason.apiValue))
            assertEquals("closed", closed.state)
            assertEquals(reason.apiValue, closed.stateReason)
        }
        assertRequest(fixture.requests[0], "PATCH", "/org/team/repo/-/issues/31",
            """{"state":"closed","state_reason":"completed"}""")
        assertRequest(fixture.requests[1], "PATCH", "/org/team/repo/-/issues/31",
            """{"state":"closed","state_reason":"not_planned"}""")
    }

    @Test
    fun pullCreationUsesTargetPathAndPreservesSourceRepositoryAndBranches() = runBlocking {
        val fixture = Fixture {
            """{"number":"42","state":"open","repo":{"path":"upstream/team/project"},
                "head":{"ref":"feature/修复 + Android","repo":{"path":"my/fork"}},
                "base":{"ref":"release/稳定","repo":{"path":"upstream/team/project"}}}"""
        }
        val created = fixture.service.createPull("upstream/team/project", CreatePullRequest(
            title = "合并修复", head = "feature/修复 + Android", base = "release/稳定",
            body = "说明", headRepo = "my/fork",
        ))
        assertEquals("42", created.number)
        assertEquals("my/fork", created.head?.repo?.path)
        assertEquals("upstream/team/project", created.repo?.path)
        assertRequest(fixture.requests.single(), "POST", "/upstream/team/project/-/pulls",
            """{"title":"合并修复","head":"feature/修复 + Android","base":"release/稳定","body":"说明","head_repo":"my/fork"}""")

        fixture.service.createPull("upstream/team/project", CreatePullRequest("同仓修复", "fix/local", "main"))
        assertRequest(fixture.requests.last(), "POST", "/upstream/team/project/-/pulls",
            """{"title":"同仓修复","head":"fix/local","base":"main"}""")
    }

    @Test
    fun pullClosingPatchesOnlyStateAndDoesNotMerge() = runBlocking {
        val fixture = Fixture { """{"number":"42","title":"原标题","state":"closed","merged":false}""" }
        val closed = fixture.service.updatePull("upstream/team/project", 42, UpdatePullRequest(state = "closed"))
        assertEquals("closed", closed.state)
        assertEquals("原标题", closed.title)
        assertFalse(closed.merged)
        assertRequest(fixture.requests.single(), "PATCH", "/upstream/team/project/-/pulls/42",
            """{"state":"closed"}""")
    }

    @Test
    fun npcWorkModeUsesTheOfficialCommentFieldForIssuesAndPulls() = runBlocking {
        val fixture = Fixture { """{"id":7,"body":"@CodeBuddy 请修复"}""" }
        val repository = CNBApiRepository(fixture.service)
        val body = "@CodeBuddy 请修复"
        for (workMode in listOf(true, false)) {
            repository.createIssueComment("org/team/repo", 31, body, workMode)
            repository.createPullComment("org/team/repo", 42, body, workMode)
            val expected = if (workMode) """{"body":"$body","work_mode":true}""" else """{"body":"$body"}"""
            assertRequest(fixture.requests[fixture.requests.size - 2], "POST",
                "/org/team/repo/-/issues/31/comments", expected)
            assertRequest(fixture.requests.last(), "POST", "/org/team/repo/-/pulls/42/comments", expected)
        }
    }

    @Test
    fun reservedIssueWritesAreBlockedBeforeNetworkWhileReadAndCommentStillWork() = runBlocking {
        val fixture = Fixture { request ->
            if (request.path.endsWith("/comments")) """{"id":7,"body":"评论"}"""
            else """{"number":"31","state":"open"}"""
        }
        val repository = CNBApiRepository(fixture.service)
        assertFalse(IssueManagementAvailability.isEnabled)
        assertReadOnly(CollaborationWriteAvailability.issueReadOnlyMessage) {
            repository.createIssue("org/team/repo", "问题", "详情")
        }
        for (reason in IssueCloseReason.entries) {
            assertReadOnly(CollaborationWriteAvailability.issueReadOnlyMessage) {
                repository.closeIssue("org/team/repo", 31, reason)
            }
        }
        assertEquals(0, fixture.requests.size)
        assertEquals("open", repository.getIssue("org/team/repo", 31).state)
        assertEquals("评论", repository.createIssueComment("org/team/repo", 31, "评论").body)
        assertEquals(listOf("GET", "POST"), fixture.requests.map { it.method })
        assertEquals("/org/team/repo/-/issues/31/comments", fixture.requests.last().path)
    }

    @Test
    fun reservedPullWritesAreBlockedBeforeNetworkWhileReadAndCommentStillWork() = runBlocking {
        val fixture = Fixture { request ->
            if (request.path.endsWith("/comments")) """{"id":7,"body":"评论"}"""
            else """{"number":"42","state":"open"}"""
        }
        val repository = CNBApiRepository(fixture.service)
        assertFalse(CollaborationWriteAvailability.pullRequestsEnabled)
        assertReadOnly(CollaborationWriteAvailability.pullRequestReadOnlyMessage) {
            repository.createPull("upstream/team/project", CreatePullRequest("修复", "fix/local", "main"))
        }
        assertReadOnly(CollaborationWriteAvailability.pullRequestReadOnlyMessage) {
            repository.closePull("upstream/team/project", 42)
        }
        assertEquals(0, fixture.requests.size)
        assertEquals("open", repository.getPull("upstream/team/project", 42).state)
        assertEquals("评论", repository.createPullComment("upstream/team/project", 42, "评论").body)
        assertEquals(listOf("GET", "POST"), fixture.requests.map { it.method })
        assertEquals("/upstream/team/project/-/pulls/42/comments", fixture.requests.last().path)
    }

    private suspend fun assertReadOnly(message: String, action: suspend () -> Unit) {
        try {
            action()
            fail("当前只读状态不应允许创建或关闭")
        } catch (failure: IllegalStateException) {
            assertEquals(message, failure.message)
        }
    }

    private fun assertRequest(request: RecordedRequest, method: String, path: String, body: String) {
        assertEquals(method, request.method)
        assertEquals(path, request.path)
        assertEquals(Json.parseToJsonElement(body), Json.parseToJsonElement(request.body))
    }

    private data class RecordedRequest(val method: String, val path: String, val body: String)

    private class Fixture(response: (RecordedRequest) -> String) {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        val service: CNBApiService = Retrofit.Builder()
            .baseUrl("https://api.example/")
            .client(OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val recorded = RecordedRequest(request.method, request.url.encodedPath,
                    Buffer().also { request.body?.writeTo(it) }.readUtf8())
                requests += recorded
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(if (request.method == "POST") 201 else 200).message("Fixture")
                    .body(response(recorded).toResponseBody(JSON_MEDIA_TYPE)).build()
            }.build())
            .addConverterFactory(Json { ignoreUnknownKeys = true }.asConverterFactory(JSON_MEDIA_TYPE))
            .build().create(CNBApiService::class.java)
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
