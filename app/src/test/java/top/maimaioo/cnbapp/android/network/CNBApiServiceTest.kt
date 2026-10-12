package top.maimaioo.cnbapp.android.network

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.MediaType.Companion.toMediaType
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class CNBApiServiceTest {

    @Test
    fun pullFilesDecodeSeparatePatchesForRepeatedFilenames() = runBlocking {
        var requestUrl: String? = null
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requestUrl = chain.request().url.toString()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""
                    [{"filename":"README.md","status":"modify","additions":1,"deletions":1,
                      "patch":"@@ -1 +1 @@\n-old\n+new","sha":"first"},
                     {"filename":"README.md","status":"add","additions":1,
                      "patch":"@@ -0,0 +1 @@\n+other","sha":"second"},
                     {"filename":"icon.png","status":"add","patch":null}]
                """.trimIndent().toResponseBody("application/json; charset=utf-8".toMediaType())).build()
        }.build()
        val service = Retrofit.Builder().baseUrl("https://api.cnb.cool/").client(client)
            .addConverterFactory(Json { ignoreUnknownKeys = true }
                .asConverterFactory("application/json; charset=utf-8".toMediaType()))
            .build().create(CNBApiService::class.java)

        val files = service.getPullFiles("org/team/upstream", 2)
        assertEquals("https://api.cnb.cool/org/team/upstream/-/pulls/2/files", requestUrl)
        assertEquals(3, files.size)
        assertEquals("@@ -1 +1 @@\n-old\n+new", files[0].patch)
        assertEquals("@@ -0,0 +1 @@\n+other", files[1].patch)
        assertEquals(null, files[2].patch)
    }

    @Test
    fun pullCommentsUseCommentEndpointAndPostTheBody() = runBlocking {
        val requests = mutableListOf<Triple<String, String, String>>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val requestBody = Buffer().also { buffer -> request.body?.writeTo(buffer) }.readUtf8()
                requests += Triple(request.method, request.url.toString(), requestBody)
                val responseBody = if (request.method == "POST") {
                    """{"id":12,"body":"Review note","author":{"username":"reviewer"}}"""
                } else {
                    "[]"
                }
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(responseBody.toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val service = Retrofit.Builder()
            .baseUrl("https://api.cnb.cool/")
            .client(client)
            .addConverterFactory(
                Json { ignoreUnknownKeys = true }
                    .asConverterFactory("application/json; charset=utf-8".toMediaType())
            )
            .build()
            .create(CNBApiService::class.java)

        service.getPullComments("org/repo", 42)
        val created = service.createPullComment("org/repo", 42, CreateCommentRequest("Review note"))

        assertEquals(
            listOf(
                Triple("GET", "https://api.cnb.cool/org/repo/-/pulls/42/comments?page=1&page_size=20", ""),
                Triple("POST", "https://api.cnb.cool/org/repo/-/pulls/42/comments", "{\"body\":\"Review note\"}"),
            ),
            requests,
        )
        assertEquals(12L, created.id)
        assertEquals("Review note", created.body)
    }

    @Test
    fun repositoryPathKeepsNestedUrlSegments() = runBlocking {
        var requestUrl: String? = null
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestUrl = chain.request().url.toString()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{}".toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val service = Retrofit.Builder()
            .baseUrl("https://api.cnb.cool/")
            .client(client)
            .addConverterFactory(
                Json { ignoreUnknownKeys = true }
                    .asConverterFactory("application/json; charset=utf-8".toMediaType())
            )
            .build()
            .create(CNBApiService::class.java)

        service.getRepo("org/repo")

        assertEquals("https://api.cnb.cool/org/repo", requestUrl)
    }

    @Test
    fun contentsPathUsesTheDedicatedFileEndpoint() = runBlocking {
        var requestUrl: String? = null
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestUrl = chain.request().url.toString()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{\"name\":\"Main.kt\",\"path\":\"src/Main.kt\",\"type\":\"blob\"}"
                        .toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val service = Retrofit.Builder()
            .baseUrl("https://api.cnb.cool/")
            .client(client)
            .addConverterFactory(
                Json { ignoreUnknownKeys = true }
                    .asConverterFactory("application/json; charset=utf-8".toMediaType())
            )
            .build()
            .create(CNBApiService::class.java)

        service.getContentsAtPath("org/repo", "src/Main.kt", ref = "main")

        assertEquals(
            "https://api.cnb.cool/org/repo/-/git/contents/src/Main.kt?ref=main",
            requestUrl,
        )
    }

    @Test
    fun commitsUseTheSwaggerShaQueryName() = runBlocking {
        var requestUrl: String? = null
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestUrl = chain.request().url.toString()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("[]".toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val service = Retrofit.Builder()
            .baseUrl("https://api.cnb.cool/")
            .client(client)
            .addConverterFactory(
                Json { ignoreUnknownKeys = true }
                    .asConverterFactory("application/json; charset=utf-8".toMediaType())
            )
            .build()
            .create(CNBApiService::class.java)

        service.getCommits("org/repo", sha = "main")

        assertEquals(
            "https://api.cnb.cool/org/repo/-/git/commits?sha=main&page=1&page_size=20",
            requestUrl,
        )
    }

    @Test
    fun myReposRequestsAllRepositoriesVisibleToTheCurrentIdentity() = runBlocking {
        var requestUrl: String? = null
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestUrl = chain.request().url.toString()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("[]".toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val service = Retrofit.Builder()
            .baseUrl("https://api.cnb.cool/")
            .client(client)
            .addConverterFactory(
                Json { ignoreUnknownKeys = true }
                    .asConverterFactory("application/json; charset=utf-8".toMediaType())
            )
            .build()
            .create(CNBApiService::class.java)

        service.getMyRepos()

        assertEquals(
            "https://api.cnb.cool/user/repos?page=1&page_size=20&role=Guest",
            requestUrl,
        )
    }

    @Test
    fun repoListDecodesTheServerSecretVisibilityLevel() = runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        """[{"path":"org/shared-config","visibility_level":"Secret"}]"""
                            .toResponseBody("application/json; charset=utf-8".toMediaType()),
                    )
                    .build()
            }
            .build()
        val service = Retrofit.Builder()
            .baseUrl("https://api.cnb.cool/")
            .client(client)
            .addConverterFactory(
                Json { ignoreUnknownKeys = true }
                    .asConverterFactory("application/json; charset=utf-8".toMediaType()),
            )
            .build()
            .create(CNBApiService::class.java)

        val repo = service.getMyRepos().single()

        assertEquals("Secret", repo.visibilityLevel)
        assertTrue(repo.isSecretRepository)
    }

    @Test
    fun buildLogsDecodeTheSwaggerDataWrapperAndCamelCaseFields() = runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        """
                        {
                          "total": 1,
                          "data": [{
                            "sn": "cnb-build-1",
                            "title": "Android Debug",
                            "status": "success",
                            "createTime": "2026-09-22T10:00:00Z",
                            "sourceRef": "main",
                            "commitTitle": "修复构建页",
                            "buildLogUrl": "https://cnb.cool/org/repo/-/build/logs/cnb-build-1"
                          }]
                        }
                        """.trimIndent().toResponseBody("application/json; charset=utf-8".toMediaType())
                    )
                    .build()
            }
            .build()
        val service = Retrofit.Builder()
            .baseUrl("https://api.cnb.cool/")
            .client(client)
            .addConverterFactory(
                Json { ignoreUnknownKeys = true }
                    .asConverterFactory("application/json; charset=utf-8".toMediaType())
            )
            .build()
            .create(CNBApiService::class.java)

        val build = service.getBuildLogs("org/repo").data.single()

        assertEquals("Android Debug", build.displayTitle)
        assertEquals("main", build.displayBranch)
        assertEquals("2026-09-22T10:00:00Z", build.displayTime)
        assertEquals("修复构建页", build.commit_title)
    }

    @Test
    fun buildStatusDecodesPipelineStatusResponse() = runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        """
                        {
                          "status": "running",
                          "pipelinesStatus": {
                            "pipeline-1": {
                              "id": "pipeline-1",
                              "name": "assemble",
                              "status": "running",
                              "duration": 1200,
                              "stages": [{"id":"stage-1","name":"compile","status":"success","duration":800}]
                            }
                          }
                        }
                        """.trimIndent().toResponseBody("application/json; charset=utf-8".toMediaType())
                    )
                    .build()
            }
            .build()
        val service = Retrofit.Builder()
            .baseUrl("https://api.cnb.cool/")
            .client(client)
            .addConverterFactory(
                Json { ignoreUnknownKeys = true }
                    .asConverterFactory("application/json; charset=utf-8".toMediaType())
            )
            .build()
            .create(CNBApiService::class.java)

        val status = service.getBuildStatus("org/repo", "build-1")

        assertEquals("running", status.status)
        assertEquals("assemble", status.pipelines_status.getValue("pipeline-1").name)
        assertEquals("compile", status.pipelines_status.getValue("pipeline-1").stages.single().name)
    }

    @Test
    fun buildStageLogUsesDocumentedBuildPipelineAndStagePath() = runBlocking {
        var requestUrl: String? = null
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestUrl = chain.request().url.toString()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        """{"status":"success","name":"unit-tests","id":"stage-1","duration":1200,"content":["BUILD SUCCESSFUL"]}"""
                            .toResponseBody("application/json; charset=utf-8".toMediaType())
                    )
                    .build()
            }
            .build()
        val service = Retrofit.Builder()
            .baseUrl("https://api.cnb.cool/")
            .client(client)
            .addConverterFactory(
                Json { ignoreUnknownKeys = true }
                    .asConverterFactory("application/json; charset=utf-8".toMediaType())
            )
            .build()
            .create(CNBApiService::class.java)

        val log = service.getBuildStageLog(
            repo = "org/team/repo",
            sn = "build-1",
            pipelineId = "pipeline-1",
            stageId = "stage-1",
        )

        assertEquals(
            "https://api.cnb.cool/org/team/repo/-/build/logs/stage/build-1/pipeline-1/stage-1",
            requestUrl,
        )
        assertEquals("BUILD SUCCESSFUL", log.content.single())

        service.getBuildStageLog(
            repo = "org/team/repo",
            sn = "build-1",
            pipelineId = "pipeline/1",
            stageId = "stage #1",
        )

        assertEquals(
            "https://api.cnb.cool/org/team/repo/-/build/logs/stage/build-1/pipeline%2F1/stage%20%231",
            requestUrl,
        )
    }
}
