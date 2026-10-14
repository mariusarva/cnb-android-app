package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import retrofit2.HttpException
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.Commit
import top.maimaioo.cnbapp.android.data.model.Note
import top.maimaioo.cnbapp.android.data.model.PullRequest
import top.maimaioo.cnbapp.android.data.model.PullRequestStatistics
import top.maimaioo.cnbapp.android.network.ChangedFile
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import top.maimaioo.cnbapp.android.ui.comments.CommentRefreshPolicy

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

    private val _statistics = MutableStateFlow(PullRequestStatistics())
    val statistics: StateFlow<PullRequestStatistics> = _statistics

    private val _comments = MutableStateFlow<List<Note>>(emptyList())
    val comments: StateFlow<List<Note>> = _comments

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _commitsLoading = MutableStateFlow(false)
    val commitsLoading: StateFlow<Boolean> = _commitsLoading
    private val _filesLoading = MutableStateFlow(false)
    val filesLoading: StateFlow<Boolean> = _filesLoading
    private val _commitsError = MutableStateFlow<String?>(null)
    val commitsError: StateFlow<String?> = _commitsError
    private val _filesError = MutableStateFlow<String?>(null)
    val filesError: StateFlow<String?> = _filesError

    private val _commentsLoading = MutableStateFlow(false)
    val commentsLoading: StateFlow<Boolean> = _commentsLoading

    private val _commentsRefreshing = MutableStateFlow(false)
    val commentsRefreshing: StateFlow<Boolean> = _commentsRefreshing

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
    private var commentsObservationVersion = 0L
    private val commentsRefreshPolicy = CommentRefreshPolicy()
    private val unconfirmedComments = mutableListOf<Note>()
    private var lastCommentPage = 0

    private var detailKey: String? = null
    private var detailVersion = 0L
    private val detailJobs = arrayOfNulls<Job>(3)
    private val tabVersions = LongArray(3)

    fun load(repoPath: String, number: Int) {
        selectDetail(repoPath, number)
        loadTab(repoPath, number, 0)
    }

    private fun selectDetail(repoPath: String, number: Int) {
        selectComments(repoPath, number)
        val key = commentKey(repoPath, number)
        if (detailKey == key) return
        detailJobs.forEach { it?.cancel() }
        detailKey = key
        detailVersion++
        _pr.value = repository.getCachedPull(repoPath, number)
        val cachedCommits = repository.getCachedPullCommits(repoPath, number)
        val cachedFiles = repository.getCachedPullFiles(repoPath, number)
        _commits.value = cachedCommits.orEmpty()
        _files.value = cachedFiles.orEmpty()
        _statistics.value = PullRequestStatistics().withFiles(cachedFiles).withCommits(cachedCommits)
        _loading.value = false
        _commitsLoading.value = false
        _filesLoading.value = false
        _error.value = null
        _commitsError.value = null
        _filesError.value = null
    }

    /** 进入概览即启动统计，与正文独立加载，并与提交/文件页复用请求和缓存。 */
    fun loadTab(repoPath: String, number: Int, tab: Int, force: Boolean = false) {
        if (tab !in 0..2) return
        selectDetail(repoPath, number)
        if (detailJobs[tab]?.isActive == true && !force) return
        // 先启动统计读取，避免概览响应慢或失败时推迟文件与完整提交的计算。
        if (tab == 0) loadStatistics(repoPath, number, force)
        val previousJob = detailJobs[tab]
        previousJob?.cancel()
        val version = detailVersion
        val tabVersion = ++tabVersions[tab]
        val loading = when (tab) { 1 -> _commitsLoading; 2 -> _filesLoading; else -> _loading }
        val error = when (tab) { 1 -> _commitsError; 2 -> _filesError; else -> _error }
        loading.value = true
        error.value = null
        detailJobs[tab] = viewModelScope.launch {
            try {
                previousJob?.join()
                when (tab) {
                    0 -> {
                        val value = repository.getPull(repoPath, number, force)
                        currentCoroutineContext().ensureActive()
                        if (version == detailVersion && tabVersion == tabVersions[tab]) {
                            _pr.value = value
                        }
                    }
                    1 -> {
                        val value = repository.getPullCommits(repoPath, number, force)
                        currentCoroutineContext().ensureActive()
                        if (version == detailVersion && tabVersion == tabVersions[tab]) {
                            _commits.value = value
                            _statistics.value = _statistics.value.withCommits(value)
                        }
                    }
                    2 -> {
                        val value = repository.getPullFiles(repoPath, number, force)
                        currentCoroutineContext().ensureActive()
                        if (version == detailVersion && tabVersion == tabVersions[tab]) {
                            _files.value = value
                            _statistics.value = _statistics.value.withFiles(value)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                AppDiagnostics.record("pr-detail", "operation_failed=true source=PullRequestDetailViewModel", DiagnosticLevel.WARN, error = failure)
                if (version == detailVersion && tabVersion == tabVersions[tab]) {
                    error.value = failure.toPullFailureMessage()
                    if (failure is HttpException && failure.code() in listOf(401, 403, 404)) {
                        when (tab) {
                            0 -> _pr.value = null
                            1 -> {
                                _commits.value = emptyList()
                                _statistics.value = _statistics.value.withCommits(null)
                            }
                            2 -> {
                                _files.value = emptyList()
                                _statistics.value = _statistics.value.withFiles(null)
                            }
                        }
                    }
                }
            } finally {
                if (version == detailVersion && tabVersion == tabVersions[tab]) loading.value = false
            }
        }
    }

    fun loadStatistics(repoPath: String, number: Int, force: Boolean = false) {
        loadTab(repoPath, number, 2, force)
        loadTab(repoPath, number, 1, force)
    }

    fun loadComments(repoPath: String, number: Int, force: Boolean = false) {
        selectComments(repoPath, number)
        val key = commentKey(repoPath, number)
        if (!force && (loadedCommentsKey == key || requestingCommentsKey == key)) return
        startCommentsRequest(repoPath, number, automatic = false)
    }

    /** 只在评论页处于前台时调用；调用协程取消会停止轮询及正在读取的评论请求。 */
    suspend fun observeComments(repoPath: String, number: Int) {
        selectComments(repoPath, number)
        val key = commentKey(repoPath, number)
        val observationVersion = ++commentsObservationVersion
        commentsRefreshPolicy.refreshOnResume()
        try {
            while (activeCommentKey == key && commentsObservationVersion == observationVersion) {
                currentCoroutineContext().ensureActive()
                val waitMillis = commentsRefreshPolicy.remainingDelay(automatic = true)
                if (waitMillis > 0L || _submittingComment.value) {
                    delay(maxOf(waitMillis, 1_000L))
                    continue
                }
                startCommentsRequest(repoPath, number, automatic = true)?.join()
            }
        } finally {
            if (activeCommentKey == key && commentsObservationVersion == observationVersion) {
                cancelCommentsRequest()
            }
        }
    }

    private fun startCommentsRequest(repoPath: String, number: Int, automatic: Boolean): Job? {
        val key = commentKey(repoPath, number)
        if (requestingCommentsKey == key) return commentsJob
        if (_submittingComment.value || commentsRefreshPolicy.remainingDelay(automatic) > 0L) return null

        requestingCommentsKey = key
        val requestVersion = ++commentsRequestVersion
        _commentsError.value = null
        _commentsLoading.value = loadedCommentsKey != key && _comments.value.isEmpty()
        _commentsRefreshing.value = true
        commentsRefreshPolicy.requestStarted()
        commentsJob = viewModelScope.launch {
            try {
                val result = mutableListOf<Note>()
                val seenComments = hashSetOf<String>()
                val firstPage = repository.getPullComments(repoPath, number, 1, COMMENTS_PAGE_SIZE)
                currentCoroutineContext().ensureActive()
                if (!isCurrentCommentsRequest(key, requestVersion)) return@launch
                // API 没有 since/sort 参数；自动刷新只检查首屏和尾部两页并按 ID 合并，避免新评论导致全量扫描。
                // 显式刷新才执行完整分页，以便同步服务端删除的评论。
                var refreshAll = !automatic || loadedCommentsKey != key
                result += firstPage.filter { seenComments.add(it.commentIdentity()) }
                if (loadedCommentsKey != key) publishComments(result)
                var page = if (refreshAll) 2 else (lastCommentPage - 1).coerceAtLeast(2)
                var lastNonEmptyPage = if (firstPage.isEmpty()) 0 else 1
                val tailStartPage = page
                var tailPageRead = false
                while (true) {
                    if (firstPage.isEmpty()) {
                        refreshAll = true
                        break
                    }
                    delay(COMMENTS_PAGE_INTERVAL_MILLIS)
                    val batch = repository.getPullComments(repoPath, number, page, COMMENTS_PAGE_SIZE)
                    currentCoroutineContext().ensureActive()
                    if (!isCurrentCommentsRequest(key, requestVersion)) return@launch
                    if (batch.isEmpty()) {
                        // 大量删除可能令原尾页消失；回到第二页，避免漏掉已前移的新评论。
                        if (!refreshAll && !tailPageRead && tailStartPage > 2) {
                            refreshAll = true
                            page = 2
                            continue
                        }
                        break
                    }
                    tailPageRead = true
                    val newComments = batch.filter { seenComments.add(it.commentIdentity()) }
                    check(newComments.isNotEmpty()) { "评论分页重复，请稍后重试" }
                    result += newComments
                    lastNonEmptyPage = page
                    // 首次分页渐进显示；刷新期间保留原列表，完成后再替换，避免闪白和滚动跳动。
                    if (loadedCommentsKey != key) publishComments(result)
                    check(page < MAX_COMMENT_PAGES) { "评论分页过多，请稍后重试" }
                    page++
                }
                if (isCurrentCommentsRequest(key, requestVersion)) {
                    publishComments(result, replace = refreshAll)
                    loadedCommentsKey = key
                    lastCommentPage = lastNonEmptyPage
                    commentsRefreshPolicy.requestSucceeded()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AppDiagnostics.record("pr-detail", "operation_failed=true source=PullRequestDetailViewModel", DiagnosticLevel.WARN, error = error)
                if (isCurrentCommentsRequest(key, requestVersion)) {
                    commentsRefreshPolicy.requestFailed(error)
                    _commentsError.value = error.toCommentFailureMessage(submitting = false)
                }
            } finally {
                if (isCurrentCommentsRequest(key, requestVersion)) {
                    requestingCommentsKey = null
                    commentsJob = null
                    _commentsLoading.value = false
                    _commentsRefreshing.value = false
                }
            }
        }
        return commentsJob
    }

    fun addComment(repoPath: String, number: Int, body: String, onDone: () -> Unit = {}) {
        val text = body.trim()
        if (text.isEmpty() || _submittingComment.value) return
        val key = commentKey(repoPath, number)
        // 避免发送前启动的旧快照覆盖刚成功发送的评论。
        cancelCommentsRequest()
        _submittingComment.value = true
        _commentSubmissionError.value = null
        viewModelScope.launch {
            try {
                val created = repository.createPullComment(repoPath, number, text)
                if (activeCommentKey == key) {
                    _commentsError.value = null
                    unconfirmedComments += created
                    _comments.value = (_comments.value + created).distinctBy { it.commentIdentity() }
                    onDone()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AppDiagnostics.record("pr-detail", "operation_failed=true source=PullRequestDetailViewModel", DiagnosticLevel.WARN, error = error)
                if (activeCommentKey == key) {
                    if (error is HttpException && error.code() == 429) commentsRefreshPolicy.requestFailed(error)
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

    private fun selectComments(repoPath: String, number: Int) {
        val key = commentKey(repoPath, number)
        if (activeCommentKey == key) return
        cancelCommentsRequest()
        activeCommentKey = key
        commentsObservationVersion++
        loadedCommentsKey = null
        lastCommentPage = 0
        unconfirmedComments.clear()
        commentsRefreshPolicy.reset()
        _comments.value = emptyList()
        _commentsError.value = null
        _commentSubmissionError.value = null
    }

    private fun cancelCommentsRequest() {
        commentsRequestVersion++
        commentsJob?.cancel()
        commentsJob = null
        requestingCommentsKey = null
        _commentsLoading.value = false
        _commentsRefreshing.value = false
    }

    private fun isCurrentCommentsRequest(key: String, version: Long): Boolean =
        activeCommentKey == key && requestingCommentsKey == key && commentsRequestVersion == version

    private fun publishComments(result: List<Note>, replace: Boolean = true) {
        val received = result.mapTo(hashSetOf()) { it.commentIdentity() }
        unconfirmedComments.removeAll { it.commentIdentity() in received }
        // 服务端短暂返回发送前快照时，保留本地已确认发送成功的评论，直到列表接口回显。
        val merged = if (replace) result else {
            val updated = result.associateBy { it.commentIdentity() }
            val existingIds = _comments.value.mapTo(hashSetOf()) { it.commentIdentity() }
            _comments.value.map { updated[it.commentIdentity()] ?: it } +
                result.filter { it.commentIdentity() !in existingIds }
        }
        _comments.value = (merged + unconfirmedComments).distinctBy { it.commentIdentity() }
    }

    private fun commentKey(repoPath: String, number: Int): String = "$repoPath#$number"

    private fun Note.commentIdentity(): String = if (id > 0L) "id:$id" else "$created_at:${author?.username}:$body"

    private fun Exception.toPullFailureMessage(): String = when (this) {
        is HttpException -> when (code()) {
            401 -> "登录状态已失效，请重新登录后重试（HTTP 401）"
            403 -> "当前账号没有读取 PR 的权限（HTTP 403）"
            404 -> "PR 或接口不存在（HTTP 404）"
            429 -> "请求过于频繁，请稍后重试（HTTP 429）"
            else -> "加载 PR 失败（HTTP ${code()}）"
        }
        else -> "加载 PR 失败，请检查网络后重试"
    }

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

private const val COMMENTS_PAGE_SIZE = 100
private const val COMMENTS_PAGE_INTERVAL_MILLIS = 500L
private const val MAX_COMMENT_PAGES = 1_000

class PullRequestDetailViewModelFactory(
    private val app: CNBApplication
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return PullRequestDetailViewModel(app) as T
    }
}
