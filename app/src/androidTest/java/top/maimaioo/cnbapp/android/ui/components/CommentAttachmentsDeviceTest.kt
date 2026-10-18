package top.maimaioo.cnbapp.android.ui.components

import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.CommentAttachmentTarget
import top.maimaioo.cnbapp.android.data.model.IssueAttachmentRequest
import top.maimaioo.cnbapp.android.data.model.IssueAttachmentUpload
import top.maimaioo.cnbapp.android.network.CNBApiService
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import top.maimaioo.cnbapp.android.repository.CommentAttachmentUploader
import top.maimaioo.cnbapp.android.ui.viewmodel.CommentAttachmentsViewModel

/** 使用真实 ContentResolver/FileProvider 验证选中文档后的读取、MIME、上传与引用交付。 */
@RunWith(AndroidJUnit4::class)
class CommentAttachmentsDeviceTest {
    @Test
    fun selectedImageAndDocumentAreReadAndUploadedWithoutLosingTheirReferences() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as CNBApplication
        assumeTrue("只测试隔离包", app.packageName.endsWith(".eligibilitytest"))
        val prepared = CopyOnWriteArrayList<IssueAttachmentRequest>()
        val sent = CopyOnWriteArrayList<ByteArray>()
        val apiClient = OkHttpClient.Builder().addInterceptor { chain ->
            val form = Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8()
            val request = Json.decodeFromString(IssueAttachmentRequest.serializer(), form)
            prepared += request
            val image = request.contentType.startsWith("image/")
            assertTrue(chain.request().url.encodedPath.endsWith("comment-${if (image) "image" else "file"}-asset-upload-url"))
            val link = if (image) """<img src="/-/imgs/issues/fixture/image.png" />"""
                else """<a href="/-/files/issues/fixture/document.txt">document.txt</a>"""
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(201).message("fixture")
                .body(Json.encodeToString(IssueAttachmentUpload.serializer(),
                    IssueAttachmentUpload("https://storage.example/upload", link)).toResponseBody("application/json".toMediaType())).build()
        }.build()
        val api = Retrofit.Builder().baseUrl("https://api.cnb.cool/").client(apiClient)
            .addConverterFactory(Json.asConverterFactory("application/json".toMediaType())).build().create(CNBApiService::class.java)
        val storageClient = OkHttpClient.Builder().addInterceptor { chain ->
            assertNull(chain.request().header("Authorization"))
            sent += Buffer().also { chain.request().body!!.writeTo(it) }.readByteArray()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("fixture").body("".toResponseBody()).build()
        }.build()
        val original = app.commentAttachmentUploader
        val field = CNBApplication::class.java.getDeclaredField("commentAttachmentUploader$" + "delegate").apply { isAccessible = true }
        field.set(app, lazyOf(CommentAttachmentUploader(CNBApiRepository(api), storageClient)))
        val owner = object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
        val directory = File(app.cacheDir, "updates/attachment-fixture").apply { mkdirs() }
        val inputs = listOf(File(directory, "image.png").apply { writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0, 0xff.toByte())) },
            File(directory, "document.txt").apply { writeText("附件读取回归") })
        try {
            val uris = inputs.map { FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", it) }
            lateinit var model: CommentAttachmentsViewModel
            instrumentation.runOnMainSync {
                model = ViewModelProvider(owner, object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T =
                        CommentAttachmentsViewModel(app, CommentAttachmentTarget("fixture/repo", 1)) as T
                })[CommentAttachmentsViewModel::class.java]
                model.add(uris)
            }
            val items = withTimeout(10_000) { model.items.first { list -> list.size == 2 && list.all { it.markdown != null || it.error != null } } }
            assertTrue(items.toString(), items.all { it.error == null && it.markdown != null && it.progress == 100 })
            assertEquals(listOf("image/png", "text/plain"), prepared.map { it.contentType })
            assertEquals(inputs.map { it.length() }, prepared.map { it.size })
            assertEquals(2, sent.size)
            inputs.zip(sent).forEach { (file, bytes) -> assertArrayEquals(file.readBytes(), bytes) }
        } finally {
            instrumentation.runOnMainSync { owner.viewModelStore.clear() }
            field.set(app, lazyOf(original))
            inputs.forEach { it.delete() }
            directory.delete()
            apiClient.dispatcher.executorService.shutdown()
            storageClient.dispatcher.executorService.shutdown()
        }
    }
}
