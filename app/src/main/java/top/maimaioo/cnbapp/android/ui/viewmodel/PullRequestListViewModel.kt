package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import retrofit2.HttpException
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.PullRequest
import top.maimaioo.cnbapp.android.data.model.Repo
import top.maimaioo.cnbapp.android.diagnostics.toSafeDiagnosticIdentifier
import top.maimaioo.cnbapp.android.repository.BuildLoadFailureKind
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import top.maimaioo.cnbapp.android.repository.toBuildLoadFailureKind

/** 带仓库路径的 PR 条目，跨仓库列表和详情导航都以两者共同标识。 */
data class PullRequestListItem(
    val repoPath: String,
    val pullRequest: PullRequest,
) {
    val identity: String get() = "$repoPath#${pullRequest.number}"
}

/** 记录失败仓库及失败页，重试时不重复请求已成功的仓库。 */
data class PullRequestRepositoryFailure(
    val repoPath: String,
    val page: Int,
    val kind: BuildLoadFailureKind,
    val statusCode: Int? = null,
    val requestId: String? = null,
)

/** 跨仓库聚合 PR，限制并发并保留可单独重试的仓库失败状态。 */
class PullRequestListViewModel(app: Application) : AndroidViewModel(app) {

    private val repository: CNBApiRepository = (app as CNBApplication).apiRepository

    private val _pullRequests = MutableStateFlow<List<PullRequestListItem>>(emptyList())
    val pullRequests: StateFlow<List<PullRequestListItem>> = _pullRequests

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _loadingMore = MutableStateFlow(false)
    val loadingMore: StateFlow<Boolean> = _loadingMore

    private val _hasMore = MutableStateFlow(false)
    val hasMore: StateFlow<Boolean> = _hasMore

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private val _failedRepositories = MutableStateFlow<List<PullRequestRepositoryFailure>>(emptyList())
    val failedRepositories: StateFlow<List<PullRequestRepositoryFailure>> = _failedRepositories

    private val resultMutex = Mutex()
    private val requestSemaphore = Semaphore(PR_REQUEST_CONCURRENCY)
    private val repoPathsWithMore = linkedSetOf<String>()
    private val failedPageByRepo = linkedMapOf<String, PullRequestRepositoryFailure>()
    private var repoPaths = emptyList<String>()
    private var currentPage = 0
    private var loaded = false

    fun loadIfNeeded() {
        if (loaded || _loading.value || _loadingMore.value) return
        refresh()
    }

    fun refresh() {
        if (_loading.value || _loadingMore.value) return
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            _pullRequests.value = emptyList()
            _failedRepositories.value = emptyList()
            _hasMore.value = false
            failedPageByRepo.clear()
            repoPathsWithMore.clear()
            currentPage = 0
            loaded = false
            try {
                repoPaths = repository.getMyRepos()
                    .filterNot(Repo::isSecretRepository)
                    .map(Repo::path)
                    .filter(String::isNotBlank)
                    .distinct()
                currentPage = 1
                fetchPage(repoPaths.map { it to currentPage })
                loaded = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _error.value = "加载 PR 列表失败"
            } finally {
                _loading.value = false
            }
        }
    }

    fun retryFailedRepositories() {
        if (_loading.value || _loadingMore.value || failedPageByRepo.isEmpty()) return
        val requests = failedPageByRepo.values.map { it.repoPath to it.page }
        viewModelScope.launch {
            _loadingMore.value = true
            try {
                fetchPage(requests)
            } finally {
                _loadingMore.value = false
            }
        }
    }

    fun loadMore() {
        if (_loading.value || _loadingMore.value || failedPageByRepo.isNotEmpty()) return
        val paths = repoPathsWithMore.toList()
        if (paths.isEmpty()) return
        val page = currentPage + 1
        currentPage = page
        viewModelScope.launch {
            _loadingMore.value = true
            try {
                fetchPage(paths.map { it to page })
            } finally {
                _loadingMore.value = false
            }
        }
    }

    private suspend fun fetchPage(requests: List<Pair<String, Int>>) = coroutineScope {
        if (requests.isEmpty()) {
            updateHasMore()
            return@coroutineScope
        }
        requests.map { (repoPath, page) ->
            async(Dispatchers.IO) {
                var fetchFailure: PullRequestRepositoryFailure? = null
                val pulls = try {
                    requestSemaphore.withPermit {
                        repository.getPulls(repoPath, page = page, pageSize = PR_PAGE_SIZE)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    fetchFailure = error.toPullRequestRepositoryFailure(repoPath, page)
                    null
                }

                resultMutex.withLock {
                    if (pulls == null) {
                        failedPageByRepo[repoPath] = checkNotNull(fetchFailure)
                    } else {
                        failedPageByRepo.remove(repoPath)
                        if (pulls.isEmpty()) {
                            repoPathsWithMore.remove(repoPath)
                        } else {
                            repoPathsWithMore.add(repoPath)
                            _pullRequests.update { existing ->
                                val byIdentity = existing.associateByTo(linkedMapOf()) { it.identity }
                                pulls.forEach { pull ->
                                    val item = PullRequestListItem(repoPath, pull)
                                    byIdentity[item.identity] = item
                                }
                                byIdentity.values.sortedPullRequests()
                            }
                        }
                    }
                    _failedRepositories.value = failedPageByRepo.values
                        .sortedBy(PullRequestRepositoryFailure::repoPath)
                    updateHasMore()
                }
            }
        }.awaitAll()
    }

    private fun updateHasMore() {
        _hasMore.value = repoPathsWithMore.isNotEmpty() || failedPageByRepo.isNotEmpty()
    }
}

internal fun pullRequestFailureReason(failure: PullRequestRepositoryFailure): String =
    when (failure.kind) {
        BuildLoadFailureKind.HTTP -> when (failure.statusCode) {
            401 -> "身份验证失败（HTTP 401）"
            403 -> "没有访问该仓库的权限（HTTP 403）"
            404 -> "仓库或接口不可用（HTTP 404）"
            408 -> "请求超时（HTTP 408）"
            429 -> "请求过于频繁（HTTP 429）"
            in 500..599 -> "服务端错误（HTTP ${failure.statusCode}）"
            null -> "HTTP 请求失败"
            else -> "HTTP 请求失败（HTTP ${failure.statusCode}）"
        }
        BuildLoadFailureKind.NETWORK -> "网络连接失败"
        BuildLoadFailureKind.TIMEOUT -> "请求超时"
        BuildLoadFailureKind.RESPONSE -> "服务端响应无法解析"
        BuildLoadFailureKind.UNKNOWN -> "未知错误"
    }

private fun Exception.toPullRequestRepositoryFailure(
    repoPath: String,
    page: Int,
): PullRequestRepositoryFailure {
    val httpException = this as? HttpException
    val requestId = httpException?.response()?.headers()?.let { headers ->
        headers["X-Request-ID"] ?: headers["X-Trace-ID"]
    }.toSafeDiagnosticIdentifier()
    return PullRequestRepositoryFailure(
        repoPath = repoPath,
        page = page,
        kind = toBuildLoadFailureKind(),
        statusCode = httpException?.code(),
        requestId = requestId,
    )
}

private fun Collection<PullRequestListItem>.sortedPullRequests(): List<PullRequestListItem> =
    sortedWith(
        compareBy<PullRequestListItem> {
            when {
                it.pullRequest.merged -> 1
                it.pullRequest.state.equals("open", ignoreCase = true) -> 0
                else -> 2
            }
        }.thenByDescending { it.pullRequest.updated_at ?: it.pullRequest.created_at.orEmpty() },
    )

class PullRequestListViewModelFactory(
    private val app: CNBApplication,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        PullRequestListViewModel(app) as T
}

private const val PR_PAGE_SIZE = 20
private const val PR_REQUEST_CONCURRENCY = 4
