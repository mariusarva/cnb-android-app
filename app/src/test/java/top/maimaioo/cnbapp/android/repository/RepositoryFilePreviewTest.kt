package top.maimaioo.cnbapp.android.repository

import java.util.Base64
import org.junit.Assert.*
import org.junit.Test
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

    private fun response(bytes: ByteArray) = ContentResponse(content = Base64.getEncoder().encodeToString(bytes), encoding = "base64")
}
