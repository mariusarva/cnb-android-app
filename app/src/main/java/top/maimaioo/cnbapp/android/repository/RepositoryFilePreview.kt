package top.maimaioo.cnbapp.android.repository

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.io.ByteArrayOutputStream
import okhttp3.ResponseBody
import top.maimaioo.cnbapp.android.data.model.ContentResponse
import top.maimaioo.cnbapp.android.data.model.RepositoryFile

internal const val MAX_FILE_PREVIEW_BYTES = 20 * 1024 * 1024

/** 限制解码大小，按图片扩展名/文件头区分预览，其余二进制给出明确提示。 */
internal fun repositoryFilePreview(path: String, response: ContentResponse): RepositoryFile {
    require(response.size <= MAX_FILE_PREVIEW_BYTES) { "文件超过 20 MB，请在浏览器中查看" }
    val content = response.content ?: error("文件内容为空")
    require(content.length <= MAX_FILE_PREVIEW_BYTES * 4 / 3 + 1024 * 1024) { "文件过大，请在浏览器中查看" }
    val bytes = when {
        response.encoding.equals("base64", ignoreCase = true) -> decodeBase64Bytes(content)
        response.encoding.isNullOrBlank() || response.encoding.equals("utf-8", ignoreCase = true) -> content.toByteArray(Charsets.UTF_8)
        else -> error("暂不支持此文件编码")
    }
    return repositoryFilePreview(path, bytes)
}

/** 即使服务端缺少/误报 Content-Length，也只读取上限内的数据。调用方负责关闭响应。 */
internal fun readFilePreviewBytes(body: ResponseBody): ByteArray {
    require(body.contentLength() <= MAX_FILE_PREVIEW_BYTES) { "文件超过 20 MB，请在浏览器中查看" }
    val input = body.byteStream()
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(32 * 1024)
    while (true) {
        val count = input.read(buffer, 0, minOf(buffer.size, MAX_FILE_PREVIEW_BYTES + 1 - output.size()))
        if (count < 0) break
        require(output.size() + count <= MAX_FILE_PREVIEW_BYTES) { "文件超过 20 MB，请在浏览器中查看" }
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

internal fun repositoryFilePreview(path: String, bytes: ByteArray): RepositoryFile {
    require(bytes.size <= MAX_FILE_PREVIEW_BYTES) { "文件超过 20 MB，请在浏览器中查看" }
    val extension = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val imageHeader = bytes.take(12).map { it.toInt() and 0xff }
    val image = extension in setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "svg", "ico", "avif", "heic", "heif") ||
        imageHeader.take(4) == listOf(0x89, 0x50, 0x4e, 0x47) ||
        imageHeader.take(3) == listOf(0xff, 0xd8, 0xff) ||
        bytes.take(6).toByteArray().toString(Charsets.US_ASCII).startsWith("GIF8")
    if (image) return RepositoryFile.Image(bytes)
    if (bytes.any { it == 0.toByte() }) return RepositoryFile.Binary(bytes.size)
    val text = runCatching {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    }.getOrNull() ?: return RepositoryFile.Binary(bytes.size)
    return RepositoryFile.Text(text)
}
