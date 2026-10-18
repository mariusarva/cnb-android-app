package top.maimaioo.cnbapp.android.repository

import java.io.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import top.maimaioo.cnbapp.android.data.model.CommentAttachmentTarget
import top.maimaioo.cnbapp.android.network.CNBApiService

class CommentAttachmentUploaderTest {
    @Test
    fun issueImagesAndFilesUseCommentPermissionsAndDeclaredMimeTypes() = runBlocking {
        val requests = mutableListOf<Pair<Request, String>>()
        val repository = repository { request, body ->
            requests += request to body
            """{"upload_url":"https://storage.example/signed?token=secret","asset_link":"/org/repo/-/assets/file"}"""
        }
        val image = repository.prepareCommentAttachment(CommentAttachmentTarget("org/repo", 31), "照片.png", 123, "image/png")
        assertEquals("https://storage.example/signed?token=secret", image.uploadUrl)
        repository.prepareCommentAttachment(CommentAttachmentTarget("org/repo", 31), "日志.txt", 456, "text/plain")
        assertEquals(listOf("/org/repo/-/issues/31/comment-image-asset-upload-url", "/org/repo/-/issues/31/comment-file-asset-upload-url"),
            requests.map { it.first.url.encodedPath })
        assertEquals(Json.parseToJsonElement("""{"name":"照片.png","size":123,"content_type":"image/png"}"""),
            Json.parseToJsonElement(requests.first().second))
        assertFalse(image.toString().contains("secret"))
    }

    @Test
    fun pullImagesUseGenericFileUploadWithoutCodeWritePermission() = runBlocking {
        val repository = repository { request, body ->
            assertEquals("/org/upstream/-/upload/files", request.url.encodedPath)
            assertTrue(body.contains("image/png"))
            """{"upload_url":"https://storage.example/upload","assets":{"path":"/org/upstream/-/assets/a.png"}}"""
        }
        assertEquals("/org/upstream/-/assets/a.png", repository.prepareCommentAttachment(
            CommentAttachmentTarget("org/upstream", 42, pullRequest = true), "a.png", 10, "image/png").assetLink)
    }

    @Test
    fun uploadStreamsOriginalBytesWithoutAuthorizationAndReturnsPersistentMarkdown() = runBlocking {
        val bytes = byteArrayOf(0, 0xff.toByte(), 1, 2)
        val file = File.createTempFile("attachment-test", ".tmp").apply { writeBytes(bytes) }
        try {
            val repository = repository { _, _ -> """{"upload_url":"https://storage.example/upload?signature=secret","asset_link":"/org/repo/-/assets/a.png"}""" }
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                assertEquals("PUT", chain.request().method)
                assertNull(chain.request().header("Authorization"))
                val buffer = Buffer()
                chain.request().body!!.writeTo(buffer)
                assertArrayEquals(bytes, buffer.readByteArray())
                response(chain.request(), "", 200)
            }.build()
            var progress = 0
            val markdown = CommentAttachmentUploader(repository, client).upload(CommentAttachmentTarget("org/repo", 1), file, "a.png", "image/png") { progress = it }
            assertEquals("![a.png](<https://cnb.cool/org/repo/-/assets/a.png>)", markdown)
            assertFalse(markdown.contains("secret"))
            assertEquals(100, progress)
        } finally { file.delete() }
    }

    @Test
    fun switchingAccountsAfterPreparationDoesNotUploadTheFile() = runBlocking {
        var generation = 1L
        var puts = 0
        val repository = repository { _, _ ->
            generation++
            """{"upload_url":"https://storage.example/upload","asset_link":"/org/repo/-/assets/a"}"""
        }
        val client = OkHttpClient.Builder().addInterceptor { chain -> puts++; response(chain.request(), "") }.build()
        val file = File.createTempFile("attachment-test", ".tmp").apply { writeText("test") }
        try {
            try {
                CommentAttachmentUploader(repository, client) { generation }.upload(CommentAttachmentTarget("org/repo", 1), file, "a", "text/plain")
                fail("切号后必须取消")
            } catch (_: CancellationException) { }
            assertEquals(0, puts)
        } finally { file.delete() }
    }

    @Test
    fun switchingAccountsDuringStreamingClosesTheNetworkCallWithAnIoException() = runBlocking {
        var generation = 1L
        val repository = repository { _, _ -> """{"upload_url":"https://storage.example/upload","asset_link":"/org/repo/-/assets/a"}""" }
        var networkFailure: Throwable? = null
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            generation++
            try {
                chain.request().body!!.writeTo(Buffer())
                fail("切号后不能继续传输")
            } catch (error: IOException) {
                networkFailure = error
                throw error
            }
            response(chain.request(), "")
        }.build()
        val file = File.createTempFile("attachment-test", ".tmp").apply { writeText("test") }
        try {
            try {
                CommentAttachmentUploader(repository, client) { generation }.upload(CommentAttachmentTarget("org/repo", 1), file, "a", "text/plain")
                fail("调用方应收到取消")
            } catch (_: CancellationException) { }
            assertTrue(networkFailure is IOException)
        } finally { file.delete() }
    }

    @Test
    fun failedPutDoesNotReturnAnAttachmentReference() = runBlocking {
        val repository = repository { _, _ -> """{"upload_url":"https://storage.example/upload","asset_link":"/org/repo/-/assets/a"}""" }
        val client = OkHttpClient.Builder().addInterceptor { chain -> response(chain.request(), "", 403) }.build()
        val file = File.createTempFile("attachment-test", ".tmp").apply { writeText("test") }
        try {
            try {
                CommentAttachmentUploader(repository, client).upload(CommentAttachmentTarget("org/repo", 1), file, "a", "text/plain")
                fail("失败上传不能插入引用")
            } catch (error: IOException) { assertTrue(error.message!!.contains("403")) }
        } finally { file.delete() }
    }

    @Test
    fun copiesUnknownLengthDocumentsAndEscapesMarkdownFileNames() {
        val output = ByteArrayOutputStream()
        assertEquals(3L, copyCommentAttachment(ByteArrayInputStream(byteArrayOf(1, 2, 3)), output))
        assertArrayEquals(byteArrayOf(1, 2, 3), output.toByteArray())
        assertEquals("[日志\\[1\\].txt](<https://cnb.cool/org/repo/-/assets/a>)",
            commentAttachmentMarkdown("日志[1].txt", "/org/repo/-/assets/a", false, "org/repo"))
        assertEquals("![a](/org/repo/-/assets/a)", commentAttachmentMarkdown("a", "![a](/org/repo/-/assets/a)", true, "org/repo"))
    }

    @Test
    fun cnbEditorHtmlReferencesAreKeptAfterUploadingOriginalBytes() = runBlocking {
        val references = listOf(
            """<img src="/-/imgs/issues/123/image.png" class="cnb-md-image__upload" />""",
            """<a href="/-/files/issues/123/log.txt" download="log.txt">log.txt</a>""",
        )
        val file = File.createTempFile("attachment-html", ".tmp").apply { writeText("fixture") }
        try {
            for (reference in references) {
                var uploaded = false
                val repository = repository { _, _ -> Json.encodeToString(
                    top.maimaioo.cnbapp.android.data.model.IssueAttachmentUpload.serializer(),
                    top.maimaioo.cnbapp.android.data.model.IssueAttachmentUpload("https://storage.example/upload", reference)) }
                val client = OkHttpClient.Builder().addInterceptor { chain ->
                    chain.request().body!!.writeTo(Buffer())
                    uploaded = true
                    response(chain.request(), "")
                }.build()
                assertEquals(reference, CommentAttachmentUploader(repository, client).upload(
                    CommentAttachmentTarget("org/repo", 1), file, "fixture", "image/png"))
                assertTrue(uploaded)
            }
        } finally { file.delete() }
    }

    @Test
    fun bareIssueImageUploadReferencesKeepTheRepositoryWhenInsertedAndDisplayed() {
        val markdown = commentAttachmentMarkdown("photo.png", "/-/imgs/issues/123/photo.png", true, "org/repo")
        assertEquals("![photo.png](<https://cnb.cool/org/repo/-/imgs/issues/123/photo.png>)", markdown)
        val destination = markdown.substringAfter("(<").substringBefore(">)")
        assertEquals("https://api.cnb.cool/org/repo/-/imgs/issues/123/photo.png",
            top.maimaioo.cnbapp.android.utils.resolveContentImageLink(destination, "org/repo"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun htmlWithUnsafeImageSourceIsNotInserted() {
        commentAttachmentMarkdown("a", """<img src="javascript:alert(1)">""", true, "org/repo")
    }

    @Test(expected = IllegalArgumentException::class)
    fun emptyDocumentsAreRejected() { copyCommentAttachment(ByteArrayInputStream(byteArrayOf()), ByteArrayOutputStream()) }

    @Test(expected = IllegalArgumentException::class)
    fun unknownLengthDocumentsStillEnforceTheUploadLimit() {
        val input = object : InputStream() {
            var remaining = MAX_COMMENT_ATTACHMENT_BYTES + 1
            override fun read(): Int = if (remaining-- > 0) 1 else -1
            override fun read(buffer: ByteArray, off: Int, len: Int): Int {
                if (remaining <= 0) return -1
                val count = minOf(remaining, len.toLong()).toInt()
                remaining -= count
                return count
            }
        }
        copyCommentAttachment(input, object : OutputStream() {
            override fun write(value: Int) = Unit
            override fun write(buffer: ByteArray, off: Int, len: Int) = Unit
        })
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsAnUnsafeServerSuppliedMarkdownReference() {
        commentAttachmentMarkdown("a", "[a](javascript:alert(1))", false, "org/repo")
    }

    @Test(expected = IllegalArgumentException::class)
    fun missingPersistentReferencesAreRejected() { commentAttachmentMarkdown("a", "", false, "org/repo") }

    private fun repository(respond: (Request, String) -> String): CNBApiRepository {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val buffer = Buffer()
            chain.request().body?.writeTo(buffer)
            response(chain.request(), respond(chain.request(), buffer.readUtf8()))
        }.build()
        return CNBApiRepository(Retrofit.Builder().baseUrl("https://api.cnb.cool/").client(client)
            .addConverterFactory(Json { ignoreUnknownKeys = true }.asConverterFactory("application/json".toMediaType()))
            .build().create(CNBApiService::class.java))
    }

    private fun response(request: Request, body: String, code: Int = 200) = Response.Builder().request(request)
        .protocol(Protocol.HTTP_1_1).code(code).message("fixture").body(body.toResponseBody("application/json".toMediaType())).build()
}
