package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import retrofit2.HttpException
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.Issue
import top.maimaioo.cnbapp.android.data.model.Label
import top.maimaioo.cnbapp.android.data.model.Note
import top.maimaioo.cnbapp.android.data.model.commentIdentity
import top.maimaioo.cnbapp.android.network.UpdateIssueRequest
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import top.maimaioo.cnbapp.android.repository.IssueMutationReadbackException
import top.maimaioo.cnbapp.android.ui.comments.CommentRefreshPolicy
import top.maimaioo.cnbapp.android.ui.comments.COMMENT_PAGE_SIZE
import top.maimaioo.cnbapp.android.ui.comments.loadCommentPages
import top.maimaioo.cnbapp.android.ui.comments.mergeCommentSnapshot
import top.maimaioo.cnbapp.android.ui.comments.commentSubmissionPermissionMessage
import top.maimaioo.cnbapp.android.ui.comments.SubmittedComment
import top.maimaioo.cnbapp.android.utils.formatIssueDate
import top.maimaioo.cnbapp.android.utils.isValidIssueDate
import top.maimaioo.cnbapp.android.utils.ISSUE_PRIORITIES
import top.maimaioo.cnbapp.android.utils.MAX_ISSUE_ASSIGNEES
import top.maimaioo.cnbapp.android.utils.MAX_ISSUE_LABELS
import top.maimaioo.cnbapp.android.utils.isValidIssueStateChange
import top.maimaioo.cnbapp.android.utils.parseRetryAfterMillis
import top.maimaioo.cnbapp.android.utils.IssueManagementAvailability

/** Issue 详情与管理；分别保留详情、评论和修改错误，失败时不清空编辑草稿。 */
class IssueDetailViewModel(app: Application) : AndroidViewModel(app) {

    private val repository: CNBApiRepository = (app as CNBApplication).apiRepository

    private val _issue = MutableStateFlow<Issue?>(null)
    val issue: StateFlow<Issue?> = _issue
    private val _comments = MutableStateFlow<List<Note>>(emptyList())
    val comments: StateFlow<List<Note>> = _comments
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error
    private val _commentsError = MutableStateFlow<String?>(null)
    val commentsError: StateFlow<String?> = _commentsError
    private val _commentsLoading = MutableStateFlow(false)
    val commentsLoading: StateFlow<Boolean> = _commentsLoading
    private val _updating = MutableStateFlow(false)
    val updating: StateFlow<Boolean> = _updating
    private val _updateError = MutableStateFlow<String?>(null)
    val updateError: StateFlow<String?> = _updateError
    private val _hasChanges = MutableStateFlow(false)
    /** 已确认至少一次管理写入，供上级列表返回时同步；包含写入成功但回读失败。 */
    val hasChanges: StateFlow<Boolean> = _hasChanges
    private val _commentSending = MutableStateFlow(false)
    val commentSending: StateFlow<Boolean> = _commentSending
    private val _submittedComment = MutableStateFlow<SubmittedComment?>(null)
    val submittedComment: StateFlow<SubmittedComment?> = _submittedComment
    private val _labels = MutableStateFlow<List<Label>>(emptyList())
    val labels: StateFlow<List<Label>> = _labels
    private val _labelsLoading = MutableStateFlow(false)
    val labelsLoading: StateFlow<Boolean> = _labelsLoading
    private val _labelsError = MutableStateFlow<String?>(null)
    val labelsError: StateFlow<String?> = _labelsError
    private val _retryAfterSeconds = MutableStateFlow(0L)
    val retryAfterSeconds: StateFlow<Long> = _retryAfterSeconds

    private var activeIssueKey: String? = null
    private var issueGeneration = 0L
    private var commentsGeneration = 0L
    private var labelsGeneration = 0L
    private var issueJob: Job? = null
    private var commentsJob: Job? = null
    private var labelsJob: Job? = null
    private var loadedLabelsRepo: String? = null
    private var requestingLabelsRepo: String? = null
    private var pendingReadbackKey: String? = null
    private var mutationKey: String? = null
    private var commentSubmissionKey: String? = null
    private var cooldownUntilMillis = 0L
    private var cooldownJob: Job? = null
    private val unconfirmedComments = mutableListOf<Note>()
    private val commentsRefreshPolicy = CommentRefreshPolicy()
    private var commentsLoaded = false
    private var lastCommentPage = 0
    private var pendingNpcPages = emptySet<Int>()
    private var commentsObservationVersion = 0L

    fun load(repoPath: String, number: Int) {
        val key = selectIssue(repoPath, number)
        if (remainingCooldownSeconds() > 0L) {
            _error.value = cooldownMessage()
            return
        }
        // 写请求执行时保留服务端将返回的新详情，避免刷新与修改相互覆盖。
        if (!_updating.value || mutationKey != key) {
            issueJob?.cancel()
            val generation = ++issueGeneration
            _loading.value = true
            _error.value = null
            issueJob = viewModelScope.launch {
                try {
                    val loaded = repository.getIssue(repoPath, number)
                    if (isCurrentIssue(key, generation)) {
                        _issue.value = loaded
                        if (pendingReadbackKey == key) {
                            pendingReadbackKey = null
                            _updateError.value = null
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    AppDiagnostics.record("issue", "operation_failed=true source=IssueDetailViewModel", DiagnosticLevel.WARN, error = failure)
                    if (isCurrentIssue(key, generation)) {
                        observeRateLimit(failure)
                        _error.value = failureMessage(failure, "加载 Issue")
                    }
                } finally {
                    if (isCurrentIssue(key, generation)) _loading.value = false
                }
            }
        }
        if (!_commentSending.value || commentSubmissionKey != key) loadComments(repoPath, number)
    }

    /** 仓库标签按完整分页结果缓存，显式刷新才重复读取。 */
    fun loadLabels(repoPath: String, force: Boolean = false) {
        if (!IssueManagementAvailability.isEnabled) return
        if (requestingLabelsRepo == repoPath || (!force && loadedLabelsRepo == repoPath)) return
        if (remainingCooldownSeconds() > 0L) {
            _labelsError.value = cooldownMessage()
            return
        }
        labelsJob?.cancel()
        if (loadedLabelsRepo != repoPath) {
            _labels.value = emptyList()
            loadedLabelsRepo = null
        }
        requestingLabelsRepo = repoPath
        val generation = ++labelsGeneration
        _labelsLoading.value = true
        _labelsError.value = null
        labelsJob = viewModelScope.launch {
            try {
                val loaded = repository.getLabels(repoPath)
                if (labelsGeneration == generation) {
                    _labels.value = loaded
                    loadedLabelsRepo = repoPath
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                AppDiagnostics.record("issue", "operation_failed=true source=IssueDetailViewModel", DiagnosticLevel.WARN, error = failure)
                if (labelsGeneration == generation) {
                    observeRateLimit(failure)
                    _labelsError.value = failureMessage(failure, "加载标签")
                }
            } finally {
                if (labelsGeneration == generation) {
                    requestingLabelsRepo = null
                    _labelsLoading.value = false
                }
            }
        }
    }

    fun setState(repoPath: String, number: Int, state: String, reason: String, onDone: () -> Unit = {}) {
        val valid = isValidIssueStateChange(state, reason)
        if (!valid) {
            _updateError.value = "请选择有效的 Issue 状态与关闭原因"
            return
        }
        mutate(repoPath, number, "修改状态", onDone) {
            repository.updateIssue(repoPath, number, UpdateIssueRequest(state = state, stateReason = reason))
        }
    }

    fun setAssignees(repoPath: String, number: Int, usernames: List<String>, onDone: () -> Unit = {}) {
        val selected = usernames.map(String::trim).distinctBy { it.lowercase(java.util.Locale.ROOT) }
        if (selected.size > MAX_ISSUE_ASSIGNEES || selected.any(String::isBlank)) {
            _updateError.value = "处理人用户名不能为空，最多支持 $MAX_ISSUE_ASSIGNEES 个处理人"
            return
        }
        mutate(repoPath, number, "设置处理人", onDone) {
            repository.setIssueAssignees(repoPath, number, selected)
        }
    }

    fun setLabels(repoPath: String, number: Int, names: List<String>, onDone: () -> Unit = {}) {
        val selected = names.distinct()
        if (selected.size > MAX_ISSUE_LABELS || selected.any(String::isBlank)) {
            _updateError.value = "标签名称不能为空，最多支持 $MAX_ISSUE_LABELS 个标签"
            return
        }
        mutate(repoPath, number, "设置标签", onDone) {
            repository.setIssueLabels(repoPath, number, selected)
        }
    }

    fun setPriority(repoPath: String, number: Int, priority: String, onDone: () -> Unit = {}) {
        if (priority !in ISSUE_PRIORITIES) {
            _updateError.value = "请选择有效的优先级"
            return
        }
        mutate(repoPath, number, "设置优先级", onDone) {
            repository.updateIssue(repoPath, number, UpdateIssueRequest(priority = priority))
        }
    }

    /** null 代表不修改；尚无服务端清空日期的明确约定，不发送空值。 */
    fun setDates(repoPath: String, number: Int, startDate: String?, endDate: String?, onDone: () -> Unit = {}) {
        if (listOfNotNull(startDate, endDate).any { !isValidIssueDate(it) }) {
            _updateError.value = "请输入有效的日期，格式为 YYYY-MM-DD"
            return
        }
        val start = startDate ?: formatIssueDate(_issue.value?.startedAt)
        val end = endDate ?: formatIssueDate(_issue.value?.endedAt)
        if (start != null && end != null && start > end) {
            _updateError.value = "开始日期不能晚于截止日期"
            return
        }
        if (startDate == null && endDate == null) {
            _updateError.value = "请选择需要修改的日期；暂不支持清空日期"
            return
        }
        mutate(repoPath, number, "设置起止日期", onDone) {
            repository.updateIssue(repoPath, number, UpdateIssueRequest(startDate = startDate, endDate = endDate))
        }
    }

    private fun mutate(
        repoPath: String,
        number: Int,
        action: String,
        onDone: () -> Unit,
        operation: suspend () -> Issue,
    ) {
        if (!IssueManagementAvailability.isEnabled) {
            _updateError.value = IssueManagementAvailability.readOnlyMessage
            return
        }
        if (_updating.value || _commentSending.value) return
        if (remainingCooldownSeconds() > 0L) {
            _updateError.value = cooldownMessage()
            return
        }
        val key = issueKey(repoPath, number)
        if (activeIssueKey != key || _issue.value == null) {
            _updateError.value = "请先加载 Issue 详情再修改"
            return
        }
        if (pendingReadbackKey == key) {
            _updateError.value = "上次修改已保存，请先刷新详情确认结果，勿重复提交"
            return
        }
        issueJob?.cancel()
        val generation = ++issueGeneration
        _loading.value = false
        mutationKey = key
        _updating.value = true
        _updateError.value = null
        viewModelScope.launch {
            try {
                val updated = operation()
                if (isCurrentIssue(key, generation)) {
                    _issue.value = updated
                    _hasChanges.value = true
                    _error.value = null
                    onDone()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                AppDiagnostics.record("issue", "operation_failed=true source=IssueDetailViewModel", DiagnosticLevel.WARN, error = failure)
                if (isCurrentIssue(key, generation)) {
                    if (failure is IssueMutationReadbackException) {
                        _hasChanges.value = true
                        pendingReadbackKey = key
                        observeRateLimit(failure.cause)
                        _updateError.value = "修改已保存，但刷新详情失败，请取消编辑后用顶部刷新确认结果，勿重复提交"
                    } else {
                        observeRateLimit(failure)
                        _updateError.value = failureMessage(failure, action)
                    }
                }
            } finally {
                mutationKey = null
                _updating.value = false
            }
        }
    }

    fun addComment(repoPath: String, number: Int, body: String, workMode: Boolean = false) {
        if (body.isBlank() || _commentSending.value || _updating.value) return
        if (remainingCooldownSeconds() > 0L) {
            _commentsError.value = cooldownMessage()
            return
        }
        val key = issueKey(repoPath, number)
        if (activeIssueKey != key) return
        cancelCommentsRequest()
        _commentsLoading.value = false
        commentSubmissionKey = key
        _commentSending.value = true
        _commentsError.value = null
        viewModelScope.launch {
            try {
                val created = repository.createIssueComment(repoPath, number, body, workMode)
                if (activeIssueKey == key) {
                    unconfirmedComments += created
                    _comments.value = (_comments.value + created).distinctBy { it.commentIdentity() }
                    _submittedComment.value = SubmittedComment(repoPath, number, body, workMode,
                        (_submittedComment.value?.id ?: 0L) + 1L)
                    // 发送成功即清稿；后续读取失败只提示刷新失败，避免重复发送评论。
                    loadComments(repoPath, number, afterSending = true)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                AppDiagnostics.record("issue", "operation_failed=true source=IssueDetailViewModel", DiagnosticLevel.WARN, error = failure)
                if (activeIssueKey == key) {
                    observeRateLimit(failure)
                    _commentsError.value = failureMessage(failure, "发表评论", workMode)
                }
            } finally {
                commentSubmissionKey = null
                _commentSending.value = false
            }
        }
    }

    /** 前台刷新评论与其附带的 NPC 状态；离开详情或进入后台时停止请求。 */
    suspend fun observeComments(repoPath: String, number: Int) {
        val key = selectIssue(repoPath, number)
        val observation = ++commentsObservationVersion
        commentsRefreshPolicy.refreshOnResume()
        try {
            while (activeIssueKey == key && commentsObservationVersion == observation) {
                currentCoroutineContext().ensureActive()
                val wait = commentsRefreshPolicy.remainingDelay(automatic = true)
                if (wait > 0L || remainingCooldownSeconds() > 0L || _commentSending.value ||
                    commentsRefreshPolicy.automaticRefreshBlocked
                ) {
                    delay(maxOf(wait, 1_000L))
                    continue
                }
                loadComments(repoPath, number, automatic = true)?.join()
            }
        } finally {
            if (activeIssueKey == key && commentsObservationVersion == observation) cancelCommentsRequest()
        }
    }

    private fun loadComments(
        repoPath: String,
        number: Int,
        afterSending: Boolean = false,
        automatic: Boolean = false,
    ): Job? {
        if (remainingCooldownSeconds() > 0L || commentsRefreshPolicy.remainingDelay(automatic) > 0L) {
            if (!automatic) _commentsError.value = if (afterSending) {
                "评论已发送，请稍后刷新查看"
            } else "评论暂时无法刷新，请稍后重试"
            return null
        }
        val key = issueKey(repoPath, number)
        if (commentsJob?.isActive == true) return commentsJob
        val generation = ++commentsGeneration
        _commentsLoading.value = _comments.value.isEmpty()
        _commentsError.value = null
        commentsRefreshPolicy.requestStarted()
        commentsJob = viewModelScope.launch {
            try {
                val loaded = loadCommentPages(
                    automatic = automatic || afterSending,
                    loaded = commentsLoaded,
                    lastPage = lastCommentPage,
                    pendingNpcPages = pendingNpcPages,
                    onProgress = { notes ->
                        if (activeIssueKey == key && commentsGeneration == generation) publishComments(notes)
                    },
                ) { page -> repository.getIssueComments(repoPath, number, page, COMMENT_PAGE_SIZE) }
                if (activeIssueKey == key && commentsGeneration == generation) {
                    publishComments(loaded.comments, replace = loaded.replace)
                    commentsLoaded = true
                    lastCommentPage = loaded.lastPage
                    pendingNpcPages = loaded.pendingNpcPages
                    commentsRefreshPolicy.requestSucceeded()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                AppDiagnostics.record("issue", "operation_failed=true source=IssueDetailViewModel", DiagnosticLevel.WARN, error = failure)
                if (activeIssueKey == key && commentsGeneration == generation) {
                    observeRateLimit(failure)
                    commentsRefreshPolicy.requestFailed(failure)
                    _commentsError.value = if (afterSending) {
                        "评论已发送，但刷新评论失败，请稍后刷新查看"
                    } else {
                        failureMessage(failure, "加载评论")
                    }
                }
            } finally {
                if (activeIssueKey == key && commentsGeneration == generation) {
                    _commentsLoading.value = false
                    commentsJob = null
                }
            }
        }
        return commentsJob
    }

    private fun cancelCommentsRequest() {
        commentsGeneration++
        commentsJob?.cancel()
        commentsJob = null
        _commentsLoading.value = false
    }

    private fun publishComments(result: List<Note>, replace: Boolean = true) {
        _comments.value = mergeCommentSnapshot(_comments.value, result, unconfirmedComments, replace)
    }

    fun clearError() { _error.value = null }
    fun clearUpdateError() { _updateError.value = null }
    fun clearCommentsError() { _commentsError.value = null }

    private fun selectIssue(repoPath: String, number: Int): String {
        val key = issueKey(repoPath, number)
        if (activeIssueKey != key) {
            issueJob?.cancel()
            commentsJob?.cancel()
            ++issueGeneration
            ++commentsGeneration
            activeIssueKey = key
            pendingReadbackKey = null
            unconfirmedComments.clear()
            commentsLoaded = false
            lastCommentPage = 0
            pendingNpcPages = emptySet()
            commentsObservationVersion++
            commentsRefreshPolicy.reset()
            commentsJob = null
            _commentsLoading.value = false
            _issue.value = null
            _comments.value = emptyList()
            _error.value = null
            _commentsError.value = null
            _updateError.value = null
            _hasChanges.value = false
        }
        return key
    }

    private fun issueKey(repoPath: String, number: Int): String = "$repoPath#$number"
    private fun isCurrentIssue(key: String, generation: Long): Boolean =
        activeIssueKey == key && issueGeneration == generation

    /** 所有下一次请求都遵守服务端冷却；倒计时按单调时钟计算，不受设备时间调整影响。 */
    private fun observeRateLimit(failure: Throwable?) {
        val httpFailure = failure as? HttpException ?: return
        if (httpFailure.code() != 429) return
        val waitMillis = parseRetryAfterMillis(httpFailure.response()?.headers()?.get("Retry-After"))
            ?.coerceAtLeast(1_000L) ?: 30_000L
        val now = SystemClock.elapsedRealtime()
        val deadline = if (waitMillis > Long.MAX_VALUE - now) Long.MAX_VALUE else now + waitMillis
        cooldownUntilMillis = maxOf(cooldownUntilMillis, deadline)
        remainingCooldownSeconds()
        cooldownJob?.cancel()
        cooldownJob = viewModelScope.launch {
            while (remainingCooldownSeconds() > 0L) delay(1_000L)
        }
    }

    private fun remainingCooldownSeconds(): Long {
        val millis = (cooldownUntilMillis - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        val seconds = millis / 1_000L + if (millis % 1_000L > 0L) 1L else 0L
        _retryAfterSeconds.value = seconds
        return seconds
    }

    private fun cooldownMessage(): String = "请求过于频繁，请等待 ${remainingCooldownSeconds()} 秒后重试"

    private fun failureMessage(failure: Exception, action: String, workMode: Boolean = false): String = when (failure) {
        is HttpException -> when (failure.code()) {
            401 -> "登录或授权已失效，请重新登录"
            403 -> when (action) {
                "发表评论" -> commentSubmissionPermissionMessage(workMode)
                "加载标签" -> "无法读取仓库标签，请检查仓库权限与 repo-notes:r 授权"
                "加载 Issue", "加载评论" -> "无法读取 Issue，请检查仓库权限与 repo-issue:r 授权"
                else -> "当前账号或授权没有操作权限，请检查仓库权限与 repo-issue:rw 授权"
            }
            404 -> if (action == "设置处理人") {
                "处理人不存在或不符合该仓库的处理人资格，请检查用户名与仓库权限"
            } else {
                "Issue 或仓库不存在，或当前账号没有访问权限"
            }
            409 -> "Issue 已发生变化，请刷新详情后再操作"
            422, 400 -> "$action 未通过服务端校验，请检查所填内容与用户资格"
            429 -> cooldownMessage()
            else -> "$action 失败（HTTP ${failure.code()}），请稍后重试"
        }
        is java.io.IOException -> "$action 失败，请检查网络连接后重试"
        else -> "$action 失败，请稍后重试"
    }
}

class IssueDetailViewModelFactory(
    private val app: CNBApplication,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = IssueDetailViewModel(app) as T
}
