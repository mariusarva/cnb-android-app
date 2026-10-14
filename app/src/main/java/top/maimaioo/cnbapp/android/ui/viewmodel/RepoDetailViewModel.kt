package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.*
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import retrofit2.HttpException
import top.maimaioo.cnbapp.android.utils.parseRetryAfterMillis

/**
 * 仓库详情 ViewModel：管理仓库详情、分支、Tag、提交、Issue、PR 数据。
 */
class RepoDetailViewModel(app: Application) : AndroidViewModel(app) {

    private val repository: CNBApiRepository = (app as CNBApplication).apiRepository

    private val _repo = MutableStateFlow<Repo?>(null)
    val repo: StateFlow<Repo?> = _repo

    private val _branches = MutableStateFlow<List<Branch>>(emptyList())
    val branches: StateFlow<List<Branch>> = _branches

    private val _tags = MutableStateFlow<List<Tag>>(emptyList())
    val tags: StateFlow<List<Tag>> = _tags

    private val _commits = MutableStateFlow<List<Commit>>(emptyList())
    val commits: StateFlow<List<Commit>> = _commits

    private val _issues = MutableStateFlow<List<Issue>>(emptyList())
    val issues: StateFlow<List<Issue>> = _issues

    private val _issuesRefreshing = MutableStateFlow(false)
    val issuesRefreshing: StateFlow<Boolean> = _issuesRefreshing

    private val _issuesError = MutableStateFlow<String?>(null)
    val issuesError: StateFlow<String?> = _issuesError

    private val _pulls = MutableStateFlow<List<PullRequest>>(emptyList())
    val pulls: StateFlow<List<PullRequest>> = _pulls

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private val _secretRepository = MutableStateFlow(false)
    /** 密钥仓库只允许在网页访问，App 不应请求其详情接口。 */
    val secretRepository: StateFlow<Boolean> = _secretRepository

    private var currentRepoPath: String? = null
    private var loadGeneration = 0L
    private var issuesGeneration = 0L
    private var loadJob: Job? = null
    private var issuesRefreshJob: Job? = null
    private var issuesRefreshNotBeforeMillis = 0L

    fun load(repoPath: String, isSecretRepository: Boolean = false) {
        if (currentRepoPath == repoPath &&
            _secretRepository.value == isSecretRepository &&
            (_repo.value != null || _secretRepository.value || _loading.value)
        ) return
        loadJob?.cancel()
        issuesRefreshJob?.cancel()
        val generation = ++loadGeneration
        val issueGeneration = ++issuesGeneration
        currentRepoPath = repoPath
        _secretRepository.value = isSecretRepository
        clearLoadedData()
        if (!repoDetailRequestsAllowed(_secretRepository.value)) {
            _loading.value = false
            _error.value = null
            return
        }
        _loading.value = true
        _error.value = null
        loadJob = viewModelScope.launch {
            try {
                supervisorScope {
                    val repo = async { loadResult { repository.getRepo(repoPath) } }
                    val branches = async { loadResult { repository.getBranches(repoPath) } }
                    val tags = async { loadResult { repository.getTags(repoPath) } }
                    val commits = async { loadResult { repository.getCommits(repoPath) } }
                    val issues = async { loadResult { repository.getIssues(repoPath, state = "open") } }
                    val pulls = async { loadResult { repository.getPulls(repoPath) } }

                    applyResult(repoPath, generation, repo.await()) { _repo.value = it }
                    applyResult(repoPath, generation, branches.await()) { _branches.value = it }
                    applyResult(repoPath, generation, tags.await()) { _tags.value = it }
                    applyResult(repoPath, generation, commits.await()) { _commits.value = it }
                    val issueResult = issues.await()
                    if (isCurrentLoad(repoPath, generation) && issuesGeneration == issueGeneration) {
                        issueResult.onSuccess { _issues.value = it }.onFailure(::recordIssueFailure)
                    }
                    applyResult(repoPath, generation, pulls.await()) { _pulls.value = it }
                }
            } finally {
                if (isCurrentLoad(repoPath, generation)) _loading.value = false
            }
        }
    }

    /** Issue 管理后仅同步该仓库的开启 Issue，保留旧列表，不重复加载其他仓库接口。 */
    fun refreshIssues(repoPath: String) {
        if (currentRepoPath != repoPath || !repoDetailRequestsAllowed(_secretRepository.value) ||
            _repo.value?.isSecretRepository == true || issuesRefreshJob?.isActive == true
        ) return
        if (SystemClock.elapsedRealtime() < issuesRefreshNotBeforeMillis) return
        val generation = ++issuesGeneration
        _issuesRefreshing.value = true
        _issuesError.value = null
        issuesRefreshJob = viewModelScope.launch {
            try {
                val refreshed = repository.getIssues(repoPath, state = "open")
                if (isCurrentIssues(repoPath, generation)) _issues.value = refreshed
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                AppDiagnostics.record("repository", "operation_failed=true source=RepoDetailViewModel", DiagnosticLevel.WARN, error = failure)
                if (isCurrentIssues(repoPath, generation)) recordIssueFailure(failure)
            } finally {
                if (isCurrentIssues(repoPath, generation)) _issuesRefreshing.value = false
            }
        }
    }

    private fun isCurrentLoad(repoPath: String, generation: Long): Boolean =
        currentRepoPath == repoPath && loadGeneration == generation && !_secretRepository.value

    private fun isCurrentIssues(repoPath: String, generation: Long): Boolean =
        currentRepoPath == repoPath && issuesGeneration == generation && !_secretRepository.value &&
            _repo.value?.isSecretRepository != true

    private suspend fun <T> loadResult(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        AppDiagnostics.record("repository", "operation_failed=true source=RepoDetailViewModel", DiagnosticLevel.WARN, error = failure)
        Result.failure(failure)
    }

    private fun <T> applyResult(repoPath: String, generation: Long, result: Result<T>, onSuccess: (T) -> Unit) {
        if (isCurrentLoad(repoPath, generation)) result.onSuccess(onSuccess).onFailure(::recordFailure)
    }

    private fun recordIssueFailure(failure: Throwable) {
        _issuesError.value = when {
            failure is HttpException && failure.code() == 429 -> {
                val waitMillis = parseRetryAfterMillis(failure.response()?.headers()?.get("Retry-After"))
                    ?.coerceAtLeast(1_000L) ?: 30_000L
                val now = SystemClock.elapsedRealtime()
                issuesRefreshNotBeforeMillis = if (waitMillis > Long.MAX_VALUE - now) Long.MAX_VALUE else now + waitMillis
                "同步 Issue 列表时请求过于频繁，请等待限流冷却结束后重试"
            }
            failure is HttpException && failure.code() in setOf(401, 403) ->
                "同步 Issue 列表失败，请检查登录授权与仓库访问权限"
            else -> "同步 Issue 列表失败，请稍后重试"
        }
    }

    private fun recordFailure(error: Throwable) {
        if (_error.value == null) {
            _error.value = error.message ?: "加载仓库数据失败"
        }
    }

    fun refresh() {
        currentRepoPath?.let { load(it) }
    }

    fun clearError() {
        _error.value = null
    }

    private fun clearLoadedData() {
        _repo.value = null
        _branches.value = emptyList()
        _tags.value = emptyList()
        _commits.value = emptyList()
        _issues.value = emptyList()
        _issuesRefreshing.value = false
        _issuesError.value = null
        issuesRefreshNotBeforeMillis = 0L
        _pulls.value = emptyList()
    }
}

/** Secret 仓库的内容 API 不应从 App 中请求。 */
internal fun repoDetailRequestsAllowed(isSecretRepository: Boolean): Boolean = !isSecretRepository

class RepoDetailViewModelFactory(
    private val app: CNBApplication
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return RepoDetailViewModel(app) as T
    }
}
