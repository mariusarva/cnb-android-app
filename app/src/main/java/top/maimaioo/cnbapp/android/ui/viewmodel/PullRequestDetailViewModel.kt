package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import retrofit2.HttpException
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.Commit
import top.maimaioo.cnbapp.android.data.model.Note
import top.maimaioo.cnbapp.android.data.model.PullRequest
import top.maimaioo.cnbapp.android.network.ChangedFile
import top.maimaioo.cnbapp.android.repository.CNBApiRepository

/**
 * PR 详情 ViewModel。
 */
class PullRequestDetailViewModel(app: Application) : AndroidViewModel(app) {

    private val repository: CNBApiRepository = (app as CNBApplication).apiRepository

    private val _pr = MutableStateFlow<PullRequest?>(null)
    val pr: StateFlow<PullRequest?> = _pr

    private val _commits = MutableStateFlow<List<Commit>>(emptyList())
    val commits: StateFlow<List<Commit>> = _commits

    private val _files = MutableStateFlow<List<ChangedFile>>(emptyList())
    val files: StateFlow<List<ChangedFile>> = _files

    private val _comments = MutableStateFlow<List<Note>>(emptyList())
    val comments: StateFlow<List<Note>> = _comments

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _commentsLoading = MutableStateFlow(false)
    val commentsLoading: StateFlow<Boolean> = _commentsLoading

    private val _submittingComment = MutableStateFlow(false)
    val submittingComment: StateFlow<Boolean> = _submittingComment

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private val _commentsError = MutableStateFlow<String?>(null)
    val commentsError: StateFlow<String?> = _commentsError

    private val _commentSubmissionError = MutableStateFlow<String?>(null)
    val commentSubmissionError: StateFlow<String?> = _commentSubmissionError

    private var commentsJob: Job? = null
    private var activeCommentKey: String? = null
    private var requestingCommentsKey: String? = null
    private var loadedCommentsKey: String? = null
    private var commentsRequestVersion = 0L

    fun load(repoPath: String, number: Int) {
        val key = commentKey(repoPath, number)
        if (activeCommentKey != key) {
            activeCommentKey = key
            commentsRequestVersion++
            commentsJob?.cancel()
            commentsJob = null
            requestingCommentsKey = null
            loadedCommentsKey = null
            _comments.value = emptyList()
            _commentsError.value = null
            _commentSubmissionError.value = null
            _commentsLoading.value = false
        }

        viewModelScope.launch {
            _loading.value = true
            try {
                _pr.value = repository.getPull(repoPath, number)
                _commits.value = repository.getPullCommits(repoPath, number)
                _files.value = repository.getPullFiles(repoPath, number)
            } catch (e: Exception) {
                _error.value = e.message ?: "加载 PR 失败"
            } finally {
                _loading.value = false
            }
        }
    }

    fun loadComments(repoPath: String, number: Int, force: Boolean = false) {
        val key = commentKey(repoPath, number)
        if (!force && (loadedCommentsKey == key || requestingCommentsKey == key)) return

        commentsJob?.cancel()
        activeCommentKey = key
        requestingCommentsKey = key
        val requestVersion = ++commentsRequestVersion
        loadedCommentsKey = null
        _comments.value = emptyList()
        _commentsError.value = null
        _commentSubmissionError.value = null
        _commentsLoading.value = true
        commentsJob = viewModelScope.launch {
            try {
                val result = repository.getPullComments(repoPath, number)
                if (commentsRequestVersion == requestVersion && requestingCommentsKey == key) {
                    _comments.value = result
                    loadedCommentsKey = key
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (commentsRequestVersion == requestVersion && requestingCommentsKey == key) {
                    _commentsError.value = error.toCommentFailureMessage(submitting = false)
                }
            } finally {
                if (commentsRequestVersion == requestVersion && requestingCommentsKey == key) {
                    requestingCommentsKey = null
                    _commentsLoading.value = false
                }
            }
        }
    }

    fun addComment(repoPath: String, number: Int, body: String, onDone: () -> Unit = {}) {
        val text = body.trim()
        if (text.isEmpty() || _submittingComment.value) return
        val key = commentKey(repoPath, number)
        _submittingComment.value = true
        _commentSubmissionError.value = null
        viewModelScope.launch {
            try {
                val created = repository.createPullComment(repoPath, number, text)
                if (activeCommentKey == key) {
                    _commentsError.value = null
                    _comments.update { existing ->
                        if (created.id > 0 && existing.any { it.id == created.id }) {
                            existing
                        } else {
                            existing + created
                        }
                    }
                    onDone()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (activeCommentKey == key) {
                    _commentSubmissionError.value = error.toCommentFailureMessage(submitting = true)
                }
            } finally {
                _submittingComment.value = false
            }
        }
    }

    fun clearCommentSubmissionError() {
        _commentSubmissionError.value = null
    }

    fun clearError() {
        _error.value = null
    }

    private fun commentKey(repoPath: String, number: Int): String = "$repoPath#$number"

    private fun Exception.toCommentFailureMessage(submitting: Boolean): String = when (this) {
        is HttpException -> when (code()) {
            401 -> "登录状态已失效，请重新登录后重试（HTTP 401）"
            403 -> if (submitting) {
                "当前账号没有发表评论的权限（HTTP 403）"
            } else {
                "当前账号没有读取评论的权限（HTTP 403）"
            }
            404 -> "PR 或评论接口不存在（HTTP 404）"
            429 -> "请求过于频繁，请稍后重试（HTTP 429）"
            in 500..599 -> "CNB 服务暂时不可用（HTTP ${code()}）"
            else -> if (submitting) "发送评论失败（HTTP ${code()}）" else "加载评论失败（HTTP ${code()}）"
        }
        else -> if (submitting) "发送评论失败，请检查网络后重试" else "加载评论失败，请检查网络后重试"
    }
}

class PullRequestDetailViewModelFactory(
    private val app: CNBApplication
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return PullRequestDetailViewModel(app) as T
    }
}
