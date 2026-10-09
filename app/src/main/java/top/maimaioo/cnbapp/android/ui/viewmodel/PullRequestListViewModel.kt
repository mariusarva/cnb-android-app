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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import retrofit2.HttpException
import java.text.SimpleDateFormat
import java.util.Locale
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
    val matchingScopes: Set<PullRequestScope> = emptySet(),
) {
    val identity: String get() = "$repoPath#${pullRequest.number}"
}

enum class PullRequestScope(val label: String) {
    CREATED("我创建的"),
    ASSIGNED("分配给我"),
}

private data class PullRequestQuery(
    val repoPath: String,
    val scope: PullRequestScope,
)

/** 记录失败的仓库归属查询及页码，重试时不重复请求已成功的查询。 */
data class PullRequestRepositoryFailure(
    val repoPath: String,
    val scope: PullRequestScope,
    val page: Int,
    val kind: BuildLoadFailureKind,
    val statusCode: Int? = null,
    val requestId: String? = null,
) {
    val identity: String get() = "$repoPath#${scope.name}"
}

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
    private val requestScheduleMutex = Mutex()
    private val queriesWithMore = linkedSetOf<PullRequestQuery>()
    private val nextPageByQuery = linkedMapOf<PullRequestQuery, Int>()
    private val failedPageByQuery = linkedMapOf<PullRequestQuery, PullRequestRepositoryFailure>()
    private var nextRequestAtMillis = 0L
    private var requestIntervalMillis = PR_REQUEST_INTERVAL_MILLIS
    private var currentUsername = ""
    private var loaded = false

    fun loadIfNeeded(username: String) {
        if (username.isBlank() || _loading.value || _loadingMore.value) return
        if (loaded && currentUsername.equals(username, ignoreCase = true)) return
        refresh(username)
    }

    fun refresh(username: String) {
        if (username.isBlank() || _loading.value || _loadingMore.value) return
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            _pullRequests.value = emptyList()
            _failedRepositories.value = emptyList()
            _hasMore.value = false
            failedPageByQuery.clear()
            queriesWithMore.clear()
            nextPageByQuery.clear()
            loaded = false
            currentUsername = username
            try {
                val repoPaths = repository.getMyRepos()
                    .filterNot(Repo::isSecretRepository)
                    .map(Repo::path)
                    .filter(String::isNotBlank)
                    .distinct()
                val queries = repoPaths.flatMap { repoPath ->
                    PullRequestScope.values().map { scope -> PullRequestQuery(repoPath, scope) }
                }
                fetchPage(queries.associateWith { 1 }, username)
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
        if (_loading.value || _loadingMore.value || failedPageByQuery.isEmpty()) return
        val requests = failedPageByQuery.values.associate { failure ->
            PullRequestQuery(failure.repoPath, failure.scope) to failure.page
        }
        viewModelScope.launch {
            _loadingMore.value = true
            try {
                fetchPage(requests, currentUsername)
            } finally {
                _loadingMore.value = false
            }
        }
    }

    fun loadMore() {
        if (_loading.value || _loadingMore.value || failedPageByQuery.isNotEmpty()) return
        val requests = queriesWithMore.associateWith { query -> nextPageByQuery.getValue(query) }
        if (requests.isEmpty()) return
        viewModelScope.launch {
            _loadingMore.value = true
            try {
                fetchPage(requests, currentUsername)
            } finally {
                _loadingMore.value = false
            }
        }
    }

    private suspend fun fetchPage(
        requests: Map<PullRequestQuery, Int>,
        username: String,
    ) = coroutineScope {
        if (requests.isEmpty()) {
            updateHasMore()
            return@coroutineScope
        }
        requests.map { (query, page) ->
            async(Dispatchers.IO) {
                var fetchFailure: PullRequestRepositoryFailure? = null
                val pulls = try {
                    requestSemaphore.withPermit {
                        getPullsWithRateLimitHandling(query, page, username)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    fetchFailure = error.toPullRequestRepositoryFailure(query, page)
                    null
                }

                resultMutex.withLock {
                    if (pulls == null) {
                        failedPageByQuery[query] = checkNotNull(fetchFailure)
                    } else {
                        failedPageByQuery.remove(query)
                        if (pulls.size < PR_PAGE_SIZE) {
                            queriesWithMore.remove(query)
                            nextPageByQuery.remove(query)
                        } else {
                            queriesWithMore.add(query)
                            nextPageByQuery[query] = page + 1
                        }
                        if (pulls.isNotEmpty()) {
                            _pullRequests.update { existing ->
                                val byIdentity = existing.associateByTo(linkedMapOf()) { it.identity }
                                pulls.forEach { pull ->
                                    val item = PullRequestListItem(query.repoPath, pull, setOf(query.scope))
                                    val existingItem = byIdentity[item.identity]
                                    byIdentity[item.identity] = existingItem?.copy(
                                        pullRequest = pull,
                                        matchingScopes = existingItem.matchingScopes + query.scope,
                                    ) ?: item
                                }
                                byIdentity.values.sortedPullRequests()
                            }
                        }
                    }
                    _failedRepositories.value = failedPageByQuery.values
                        .sortedWith(
                            compareBy<PullRequestRepositoryFailure> { it.repoPath }
                                .thenBy { it.scope.ordinal },
                        )
                    updateHasMore()
                }
            }
        }.awaitAll()
    }

    private suspend fun getPullsWithRateLimitHandling(
        query: PullRequestQuery,
        page: Int,
        username: String,
    ): List<PullRequest> {
        var retriedAfterRateLimit = false
        while (true) {
            awaitRequestWindow()
            try {
                return repository.getPulls(
                    query.repoPath,
                    authors = username.takeIf { query.scope == PullRequestScope.CREATED },
                    assignees = username.takeIf { query.scope == PullRequestScope.ASSIGNED },
                    page = page,
                    pageSize = PR_PAGE_SIZE,
                )
            } catch (error: HttpException) {
                if (error.code() != HTTP_TOO_MANY_REQUESTS) throw error

                val retryAfterMillis = error.retryAfterMillis()
                deferRequests(retryAfterMillis)
                if (retriedAfterRateLimit) throw error
                retriedAfterRateLimit = true
            }
        }
    }

    /** 排开跨仓库请求；429 后所有尚未发出的 PR 请求都等待服务端给出的冷却时间。 */
    private suspend fun awaitRequestWindow() {
        while (true) {
            val waitMillis = requestScheduleMutex.withLock {
                val now = System.nanoTime() / NANOS_PER_MILLISECOND
                val remaining = nextRequestAtMillis - now
                if (remaining <= 0L) {
                    nextRequestAtMillis = now + requestIntervalMillis
                    0L
                } else {
                    remaining
                }
            }
            if (waitMillis <= 0L) return
            delay(waitMillis)
        }
    }

    private suspend fun deferRequests(delayMillis: Long) {
        requestScheduleMutex.withLock {
            val now = System.nanoTime() / NANOS_PER_MILLISECOND
            nextRequestAtMillis = maxOf(nextRequestAtMillis, now + delayMillis)
            requestIntervalMillis = maxOf(requestIntervalMillis, RATE_LIMITED_REQUEST_INTERVAL_MILLIS)
        }
    }

    private fun updateHasMore() {
        _hasMore.value = queriesWithMore.isNotEmpty() || failedPageByQuery.isNotEmpty()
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
    query: PullRequestQuery,
    page: Int,
): PullRequestRepositoryFailure {
    val httpException = this as? HttpException
    val requestId = httpException?.response()?.headers()?.let { headers ->
        headers["X-Request-ID"] ?: headers["X-Trace-ID"]
    }.toSafeDiagnosticIdentifier()
    return PullRequestRepositoryFailure(
        repoPath = query.repoPath,
        scope = query.scope,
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
private const val PR_REQUEST_CONCURRENCY = 2
private const val PR_REQUEST_INTERVAL_MILLIS = 300L
private const val RATE_LIMITED_REQUEST_INTERVAL_MILLIS = 1_000L
private const val DEFAULT_RATE_LIMIT_RETRY_MILLIS = 5_000L
private const val MAX_AUTOMATIC_RETRY_AFTER_MILLIS = 120_000L
private const val HTTP_TOO_MANY_REQUESTS = 429
private const val NANOS_PER_MILLISECOND = 1_000_000L

private fun HttpException.retryAfterMillis(): Long {
    val retryAfter = response()?.headers()?.get("Retry-After")?.trim()
    val requestedDelay = retryAfter?.toLongOrNull()?.let { seconds ->
        seconds.coerceAtLeast(0L).saturatedMultiply(1_000L)
    } ?: retryAfter?.let(::parseHttpDateDelayMillis)

    return (requestedDelay ?: DEFAULT_RATE_LIMIT_RETRY_MILLIS)
        .coerceIn(1L, MAX_AUTOMATIC_RETRY_AFTER_MILLIS)
}

private fun parseHttpDateDelayMillis(value: String): Long? = runCatching {
    val formatter = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)
    formatter.isLenient = false
    formatter.parse(value)?.time?.minus(System.currentTimeMillis())
}.getOrNull()

private fun Long.saturatedMultiply(multiplier: Long): Long =
    if (this > Long.MAX_VALUE / multiplier) Long.MAX_VALUE else this * multiplier
