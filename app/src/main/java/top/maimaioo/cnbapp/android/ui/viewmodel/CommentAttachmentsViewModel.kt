package top.maimaioo.cnbapp.android.ui.viewmodel

import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.CommentAttachmentTarget
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import top.maimaioo.cnbapp.android.repository.*

data class CommentAttachmentItem(val id: String, val name: String, val progress: Int = 0,
    val error: String? = null, val markdown: String? = null)

/** 旋转屏幕后继续上传，移除或退出页面时取消；失败附件和文字草稿互不覆盖。 */
class CommentAttachmentsViewModel(private val app: CNBApplication, private val target: CommentAttachmentTarget) : ViewModel() {
    private val mutableItems = MutableStateFlow<List<CommentAttachmentItem>>(emptyList())
    val items = mutableItems.asStateFlow()
    private val sources = mutableMapOf<String, Uri>()
    private val files = mutableMapOf<String, StagedAttachment>()
    private val jobs = mutableMapOf<String, Job>()
    private val uploadMutex = Mutex()
    private val generation = app.oauthManager.accountGeneration.value

    init {
        viewModelScope.launch {
            app.oauthManager.accountGeneration.first { it != generation }
            jobs.values.toList().forEach(Job::cancel)
            files.values.forEach { it.file.delete() }
            files.clear()
            sources.clear()
            mutableItems.value = emptyList()
        }
    }

    fun add(uris: List<Uri>) {
        if (app.oauthManager.accountGeneration.value != generation) return
        uris.distinct().forEach { uri ->
            val id = UUID.randomUUID().toString()
            sources[id] = uri
            mutableItems.update { it + CommentAttachmentItem(id, "正在读取附件…") }
            start(id)
        }
    }

    fun retry(id: String) {
        if (jobs[id]?.isActive == true || id !in sources) return
        mutableItems.update { list -> list.map { if (it.id == id) it.copy(error = null, progress = 0) else it } }
        start(id)
    }

    fun remove(id: String) {
        jobs.remove(id)?.cancel()
        sources.remove(id)
        files.remove(id)?.file?.delete()
        mutableItems.update { it.filterNot { item -> item.id == id } }
    }

    private fun start(id: String) {
        jobs[id] = viewModelScope.launch {
            try {
                uploadMutex.withLock {
                    val staged = files[id] ?: stage(id).also { files[id] = it }
                    mutableItems.update { list -> list.map { if (it.id == id) it.copy(name = staged.name) else it } }
                    val markdown = app.commentAttachmentUploader.upload(target, staged.file, staged.name, staged.contentType) { progress ->
                        mutableItems.update { list -> list.map { if (it.id == id) it.copy(progress = progress) else it } }
                    }
                    if (app.oauthManager.accountGeneration.value != generation) throw CancellationException()
                    // 引用保留在状态中直到 UI 确认插入，旋转屏幕/输入法组词不会丢事件。
                    mutableItems.update { list -> list.map { if (it.id == id) it.copy(markdown = markdown) else it } }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AppDiagnostics.record("comment-attachment", "upload_failed=true", DiagnosticLevel.WARN, error = error)
                val message = when {
                    error is HttpException && error.code() == 403 -> "没有附件上传权限"
                    error is HttpException && error.code() == 429 -> "上传过于频繁，请稍后重试"
                    error is HttpException -> "上传失败（HTTP ${error.code()}），请重试"
                    error is IllegalArgumentException -> error.message ?: "附件不可用"
                    else -> "上传失败，请重试"
                }
                mutableItems.update { list -> list.map { if (it.id == id) it.copy(error = message) else it } }
            } finally {
                jobs.remove(id)
            }
        }
    }

    private suspend fun stage(id: String): StagedAttachment {
        val uri = sources[id] ?: throw CancellationException()
        val file = File(app.cacheDir, "comment-attachment-$id.tmp")
        try {
            return withContext(Dispatchers.IO) {
                val resolver = app.contentResolver
                var name = "附件"
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameColumn >= 0) name = cursor.getString(nameColumn)?.takeIf(String::isNotBlank) ?: name
                        val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) {
                            require(cursor.getLong(sizeColumn) <= MAX_COMMENT_ATTACHMENT_BYTES) { "单个附件不能超过 50 MB" }
                        }
                    }
                }
                val context = currentCoroutineContext()
                resolver.openInputStream(uri)?.use { input ->
                    file.outputStream().use { output -> copyCommentAttachment(input, output) { context.ensureActive() } }
                } ?: error("无法读取附件")
                StagedAttachment(file, name, resolver.getType(uri) ?: "application/octet-stream")
            }
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }

    override fun onCleared() {
        jobs.values.toList().forEach(Job::cancel)
        files.values.forEach { it.file.delete() }
    }

    private data class StagedAttachment(val file: File, val name: String, val contentType: String)
}
