package top.maimaioo.cnbapp.android.repository

import java.util.Base64
import org.junit.Assert.*
import org.junit.Test
import okhttp3.ResponseBody.Companion.toResponseBody
import top.maimaioo.cnbapp.android.data.model.ContentResponse
import top.maimaioo.cnbapp.android.data.model.RepositoryFile

class RepositoryFilePreviewTest {
    @Test
    fun pngPreviewKeepsBinaryBytesThatCannotRoundTripThroughUtf8() {
        val bytes = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0, 0xff.toByte())
        val preview = repositoryFilePreview("docs/图片.png", response(bytes)) as RepositoryFile.Image
        assertArrayEquals(bytes, preview.bytes)
        assertTrue(repositoryFilePreview("no-extension", response(bytes)) is RepositoryFile.Image)
    }

    @Test
    fun svgAndEmptyTextStillWorkAndBinaryIsNotRenderedAsGarbledText() {
        assertTrue(repositoryFilePreview("icon.SVG", response("<svg/>".toByteArray())) is RepositoryFile.Image)
        assertEquals(RepositoryFile.Text(""), repositoryFilePreview("empty.txt", response(byteArrayOf())))
        assertEquals(RepositoryFile.Text("你好\n正文"), repositoryFilePreview("readme.md", response("你好\n正文".toByteArray())))
        assertTrue(repositoryFilePreview("archive.zip", response(byteArrayOf(0, 0xff.toByte()))) is RepositoryFile.Binary)
        assertTrue(repositoryFilePreview("unknown", response(byteArrayOf(0xff.toByte()))) is RepositoryFile.Binary)
    }

    @Test(expected = IllegalArgumentException::class)
    fun oversizedFilesAreRejectedBeforeAllocatingDecodedImages() {
        repositoryFilePreview("large.png", ContentResponse(content = "", encoding = "base64", size = MAX_FILE_PREVIEW_BYTES + 1L))
    }

    @Test
    fun rawStreamKeepsAllBytesAndClosesWithTheResponse() {
        val bytes = byteArrayOf(0, 0xff.toByte(), 2)
        bytes.toResponseBody().use { assertArrayEquals(bytes, readFilePreviewBytes(it)) }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rawStreamStillEnforcesTheSizeLimitWhenLengthIsUnknown() {
        val source = okio.Buffer().write(ByteArray(MAX_FILE_PREVIEW_BYTES + 1))
        object : okhttp3.ResponseBody() {
            override fun contentType(): okhttp3.MediaType? = null
            override fun contentLength() = -1L
            override fun source() = source
        }.use { readFilePreviewBytes(it) }
    }

    private fun response(bytes: ByteArray) = ContentResponse(content = Base64.getEncoder().encodeToString(bytes), encoding = "base64")
}
