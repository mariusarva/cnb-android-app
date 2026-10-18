package top.maimaioo.cnbapp.android.ui.components

import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil.ImageLoader
import coil.EventListener
import coil.decode.SvgDecoder
import coil.request.ImageRequest
import coil.request.SuccessResult
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.network.ApiClient
import top.maimaioo.cnbapp.android.ui.theme.CNBTheme

/** 真实 Android 解码和 Compose 图片预览；只在隔离包运行，网络响应由夹具提供。 */
@RunWith(AndroidJUnit4::class)
class ContentImageDeviceTest {
    @get:Rule val composeRule = createComposeRule()
    private lateinit var app: CNBApplication
    private lateinit var originalLoader: ImageLoader
    private lateinit var loader: ImageLoader
    private val loadedImages = AtomicInteger()
    private val imageRequests = CopyOnWriteArrayList<Request>()
    private var originalAccessToken: String? = null
    private var originalRefreshToken: String? = null
    private var originalExpiresAt = 0L
    private val png by lazy {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.BLUE)
        ByteArrayOutputStream().use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
            bitmap.recycle()
            output.toByteArray()
        }
    }

    @Before
    fun prepareIsolatedImageLoader() {
        app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as CNBApplication
        assumeTrue("不修改日常 App", app.packageName.endsWith(".eligibilitytest"))
        originalAccessToken = app.tokenStore.accessToken
        originalRefreshToken = app.tokenStore.refreshToken
        originalExpiresAt = app.tokenStore.expiresAtMillis
        app.tokenStore.saveCredentials("content-image-fixture", null, System.currentTimeMillis() + 3_600_000)
        originalLoader = app.contentImageLoader
        loader = ImageLoader.Builder(app).components { add(SvgDecoder.Factory()) }
            .okHttpClient(ApiClient.createContentHttpClient(app.tokenStore, app.oauthManager).newBuilder().addInterceptor { chain ->
                val request = chain.request()
                imageRequests += request
                if (request.url.host == "api.cnb.cool") {
                    check(request.url.encodedPath.startsWith("/fixture/repo/-/imgs/"))
                    check(request.header("Authorization") == "Bearer content-image-fixture")
                } else {
                    check(request.url.host == "external.example")
                    check(request.header("Authorization") == null)
                }
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                    .body(png.toResponseBody()).build()
            }.build())
            .eventListener(object : EventListener {
                override fun onSuccess(request: ImageRequest, result: SuccessResult) { loadedImages.incrementAndGet() }
            }).build()
        replaceLoader(loader)
    }

    @After
    fun restoreLoader() {
        if (::originalLoader.isInitialized) replaceLoader(originalLoader)
        if (::loader.isInitialized) loader.shutdown()
        if (::originalLoader.isInitialized) {
            app.tokenStore.accessToken = originalAccessToken
            app.tokenStore.refreshToken = originalRefreshToken
            app.tokenStore.expiresAtMillis = originalExpiresAt
        }
    }

    @Test
    fun repositoryPngAndSvgBytesDecodeAndOpenTheSharedPreview(): Unit = runBlocking {
        assertTrue(loader.execute(ImageRequest.Builder(app).data(png).build()) is SuccessResult)
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="16" height="16"><rect width="16" height="16" fill="blue"/></svg>""".toByteArray()
        assertTrue(loader.execute(ImageRequest.Builder(app).data(svg).build()) is SuccessResult)
        composeRule.setContent { CNBTheme { ContentImage(png, "仓库 PNG") } }
        composeRule.waitUntil(5_000) { loadedImages.get() >= 3 }
        composeRule.onNodeWithContentDescription("仓库 PNG").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("关闭").assertIsDisplayed().performClick()
    }

    @Test
    fun cnbHtmlImageCommentLoadsAsAnImageInsteadOfLiteralMarkup() {
        composeRule.setContent {
            CNBTheme { MarkdownContent("""<img src="/-/imgs/issues/123/image.png" alt="CNB 上传图片" class="cnb-md-image__upload" />""", repoPath = "fixture/repo") }
        }
        composeRule.waitUntil(5_000) { loadedImages.get() > 0 }
        assertEquals("https://api.cnb.cool/fixture/repo/-/imgs/issues/123/image.png", imageRequests.single().url.toString())
        composeRule.onNodeWithContentDescription("CNB 上传图片").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("关闭").assertIsDisplayed().performClick()
    }

    @Test
    fun markdownAndPreviouslyInsertedAbsoluteImagesLoadWithoutSharingCredentialsWithExternalImages() {
        composeRule.setContent {
            CNBTheme { MarkdownContent("""
                ![PR 图片](/-/imgs/pulls/123/pr.png)
                ![旧版图片](https://cnb.cool/-/imgs/issues/123/legacy.png)
                ![外链图片](https://external.example/photo.png)
            """.trimIndent(), repoPath = "fixture/repo") }
        }
        composeRule.waitUntil(5_000) { loadedImages.get() == 3 }
        assertEquals(setOf(
            "https://api.cnb.cool/fixture/repo/-/imgs/pulls/123/pr.png",
            "https://api.cnb.cool/fixture/repo/-/imgs/issues/123/legacy.png",
            "https://external.example/photo.png",
        ), imageRequests.map { it.url.toString() }.toSet())
    }

    private fun replaceLoader(value: ImageLoader) {
        CNBApplication::class.java.getDeclaredField("contentImageLoader$" + "delegate")
            .apply { isAccessible = true }.set(app, lazyOf(value))
    }
}
