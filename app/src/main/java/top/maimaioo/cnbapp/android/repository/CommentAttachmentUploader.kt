package top.maimaioo.cnbapp.android.repository

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.BufferedSink
import top.maimaioo.cnbapp.android.data.model.CommentAttachmentTarget
import top.maimaioo.cnbapp.android.utils.resolveContentLink
import top.maimaioo.cnbapp.android.utils.htmlAttachmentDestination

internal const val MAX_COMMENT_ATTACHMENT_BYTES = 50L * 1024 * 1024

/** 文件先落入私有临时目录，取得真实长度；未知长度的文档提供方也可上传。 */
internal fun copyCommentAttachment(input: InputStream, output: OutputStream, ensureActive: () -> Unit = {}): Long {
    val buffer = ByteArray(32 * 1024)
    var size = 0L
    while (true) {
        ensureActive()
        val count = input.read(buffer)
        if (count < 0) break
        size += count
        require(size <= MAX_COMMENT_ATTACHMENT_BYTES) { "单个附件不能超过 50 MB" }
        output.write(buffer, 0, count)
    }
    require(size > 0) { "不能上传空文件" }
    return size
}

/** 预签名上传使用独立客户端，绝不向对象存储附带 CNB Token。 */
class CommentAttachmentUploader(
    private val repository: CNBApiRepository,
    private val client: OkHttpClient = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(30, TimeUnit.SECONDS).writeTimeout(120, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build(),
    private val accountGeneration: () -> Long = { 0L },
) {
    suspend fun upload(target: CommentAttachmentTarget, file: File, name: String, contentType: String,
        onProgress: (Int) -> Unit = {}): String {
        val fileSize = file.length()
        require(fileSize in 1..MAX_COMMENT_ATTACHMENT_BYTES) { "附件为空或超过 50 MB" }
        val generation = accountGeneration()
        val prepared = repository.prepareCommentAttachment(target, name, fileSize, contentType)
        checkGeneration(generation)
        val url = prepared.uploadUrl.toHttpUrlOrNull()
        require(url?.isHttps == true && url.username.isEmpty() && url.password.isEmpty()) { "附件上传地址无效" }
        // 在发送文件之前验证服务端返回的持久引用，避免上传成功却无法插入评论。
        val markdown = commentAttachmentMarkdown(name, prepared.assetLink, contentType.startsWith("image/"), target.repoPath)
        val context = currentCoroutineContext()
        val body = object : RequestBody() {
            override fun contentType() = contentType.toMediaTypeOrNull()
            override fun contentLength() = fileSize
            override fun writeTo(sink: BufferedSink) {
                file.inputStream().use { input ->
                    val buffer = ByteArray(32 * 1024)
                    var written = 0L
                    while (true) {
                        // OkHttp 网络线程只抛 IOException，协程取消由 await 回到调用方处理。
                        if (!context.isActive || accountGeneration() != generation) throw IOException("附件上传已取消")
                        val count = input.read(buffer)
                        if (count < 0) break
                        sink.write(buffer, 0, count)
                        written += count
                        onProgress((written * 100 / contentLength()).toInt().coerceIn(0, 100))
                    }
                }
            }
        }
        val call = client.newCall(Request.Builder().url(requireNotNull(url)).put(body).build())
        val response = try {
            suspendCancellableCoroutine<Int> { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                    override fun onResponse(call: Call, response: Response) {
                        // 响应先关闭再交付结果，避免协程取消与回调竞争时泄漏连接。
                        val code = response.use { it.code }
                        if (continuation.isActive) continuation.resume(code)
                    }
                })
            }
        } catch (error: IOException) {
            checkGeneration(generation)
            throw error
        }
        if (response !in 200..299) throw IOException("附件上传失败（HTTP $response）")
        checkGeneration(generation)
        return markdown
    }

    private fun checkGeneration(expected: Long) {
        if (accountGeneration() != expected) throw CancellationException("登录会话已切换")
    }
}

internal fun commentAttachmentMarkdown(name: String, assetLink: String, image: Boolean, repoPath: String): String {
    val value = assetLink.trim()
    require(value.isNotEmpty()) { "附件链接为空" }
    if (value.startsWith("<")) {
        val destination = htmlAttachmentDestination(value)
        require(destination != null && resolveContentLink(destination, repoPath)?.startsWith("https://") == true) { "附件链接无效" }
        return value
    }
    // Issue 专用接口有时直接返回完整 Markdown 引用，保留服务端给出的附件标识。
    if ((value.startsWith("![") || value.startsWith("[")) && value.contains("](") && value.endsWith(")")) {
        val destination = value.substringAfter("](").dropLast(1).removeSurrounding("<", ">")
        require(resolveContentLink(destination, repoPath)?.startsWith("https://") == true) { "附件链接无效" }
        return value
    }
    val url = resolveContentLink(value, repoPath)?.takeIf { it.startsWith("https://") }
        ?: error("附件链接无效")
    val label = name.replace("\\", "\\\\").replace("[", "\\[").replace("]", "\\]")
        .replace('\n', ' ').replace('\r', ' ')
    return "${if (image) "!" else ""}[$label](<$url>)"
}
