package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import retrofit2.HttpException
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.PullRequest
import top.maimaioo.cnbapp.android.data.model.targetRepoPath
import top.maimaioo.cnbapp.android.diagnostics.toSafeDiagnosticIdentifier
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticResult
import top.maimaioo.cnbapp.android.repository.BuildLoadFailureKind
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import top.maimaioo.cnbapp.android.repository.PullRequestPageKey
import top.maimaioo.cnbapp.android.repository.PullRequestRepositoryUnavailableException
import top.maimaioo.cnbapp.android.repository.PullRequestPeriod
import top.maimaioo.cnbapp.android.repository.updatedSince
import top.maimaioo.cnbapp.android.repository.toBuildLoadFailureKind
import top.maimaioo.cnbapp.android.utils.parseCnbTimestamp
import java.util.TimeZone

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

enum class PullRequestLoadState(val apiValue: String, val label: String) {
    ALL("all", "全部状态"),
    // 仅用于恢复旧版缓存；新扫描不再按状态拆成两组请求。
    OPEN("open", "开启"),
    CLOSED("closed", "关闭"),
}

private data class PullRequestQuery(
    val repoPath: String,
    val scope: PullRequestScope,
    val state: PullRequestLoadState,
    val updatedTimeBegin: String?,
)

/** 记录失败的仓库归属查询及页码，重试时不重复请求已成功的查询。 */
data class PullRequestRepositoryFailure(
    val repoPath: String,
    val scope: PullRequestScope,
    val page: Int,
    val kind: BuildLoadFailureKind,
    val statusCode: Int? = null,
    val requestId: String? = null,
    val state: PullRequestLoadState = PullRequestLoadState.ALL,
) {
    val repositoryUnavailable: Boolean get() = statusCode == 404
    val identity: String get() = if (repositoryUnavailable) repoPath else "$repoPath#${scope.name}#${state.name}"
}

/** 跨仓库聚合 PR，限制并发并保留可单独重试的仓库失败状态。 */
class PullRequestListViewModel(app: Application) : AndroidViewModel(app) {

    private val repository: CNBApiRepository = (app as CNBApplication).apiRepository

    private val _timePeriod = MutableStateFlow(PullRequestPeriod.THREE_MONTHS)
    val timePeriod: StateFlow<PullRequestPeriod> = _timePeriod
    private var updatedTimeBegin = _timePeriod.value.updatedTimeBegin()
    private var periodChangeJob: Job? = null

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
    private val pendingPages = linkedMapOf<PullRequestQuery, Int>()
    private val queriesWithMore = linkedSetOf<PullRequestQuery>()
    private val nextPageByQuery = linkedMapOf<PullRequestQuery, Int>()
    private val failedPageByQuery = linkedMapOf<PullRequestQuery, PullRequestRepositoryFailure>()
    private var loadJob: Job? = null
    private var active = false
    private var activeVersion = 0L
    private var currentUsername = ""
    private var loaded = false
    private var lastLoadedAtNanos = 0L
    private var forceRefreshPending = false
    private var repositoryPaths: Set<String> = emptySet()
    private val queryPages = linkedMapOf<PullRequestQuery, MutableMap<Int, List<PullRequest>>>()

    fun setTimePeriod(period: PullRequestPeriod) {
        if (_timePeriod.value == period) return
        _timePeriod.value = period
        AppDiagnostics.record("pr-list", "time_period=${period.name}")
        updatedTimeBegin = period.updatedTimeBegin()
        loaded = false
        // 先取消旧范围扫描，旧响应不能覆盖新范围的列表或失败提示。
        val previousJob = loadJob
        previousJob?.cancel()
        periodChangeJob?.cancel()
        pendingPages.clear()
        queriesWithMore.clear()
        nextPageByQuery.clear()
        failedPageByQuery.clear()
        _failedRepositories.value = emptyList()
        _hasMore.value = false
        _error.value = null
        queryPages.clear()
        restorePages(repository.getCachedPullPages(), currentUsername)
        periodChangeJob = viewModelScope.launch {
            previousJob?.join()
            if (_timePeriod.value == period && active) refresh(currentUsername, force = false)
        }
    }

    fun loadIfNeeded(username: String) {
        if (!active || username.isBlank() || _loading.value || _loadingMore.value) return
        if (currentUsername.equals(username, ignoreCase = true) && pendingPages.isNotEmpty() &&
            updatedTimeBegin == _timePeriod.value.updatedTimeBegin()
        ) {
            resumePendingPages()
            return
        }
        if (loaded && currentUsername.equals(username, ignoreCase = true) &&
            updatedTimeBegin == _timePeriod.value.updatedTimeBegin() &&
            System.nanoTime() - lastLoadedAtNanos < PR_LIST_FRESH_NANOS) return
        refresh(username, force = false)
    }

    fun refresh(username: String, force: Boolean = true) {
        if (!active || username.isBlank() || _loading.value || _loadingMore.value) return
        _loading.value = true
        AppDiagnostics.record("pr-list", "scan_started=true period=${_timePeriod.value.name} force=$force", result = DiagnosticResult.START)
        forceRefreshPending = force
        val date = _timePeriod.value.updatedTimeBegin()
        if (date != updatedTimeBegin) queryPages.clear()
        updatedTimeBegin = date
        // 新页面也能立即复用共享分页缓存；刷新期间保留旧值，成功页按查询替换。
        if (!currentUsername.equals(username, ignoreCase = true)) queryPages.clear()
        restorePages(repository.getCachedPullPages(), username)
        loadJob = viewModelScope.launch {
            _error.value = null
            _failedRepositories.value = emptyList()
            _hasMore.value = false
            failedPageByQuery.clear()
            queriesWithMore.clear()
            nextPageByQuery.clear()
            pendingPages.clear()
            loaded = false
            currentUsername = username
            try {
                // 磁盘恢复不阻塞主线程，也不等待仓库目录或第一条网络请求。
                restorePages(repository.restorePullListCache(), username)
                val repoPaths = repository.getPullRequestRepoPaths(forceRefresh = force)
                repositoryPaths = repoPaths.toSet()
                queryPages.keys.retainAll { it.repoPath in repoPaths }
                publishPages()
                val queries = queriesForRepositories(repoPaths)
                AppDiagnostics.record("pr-list", "repositories=${repoPaths.size} queries=${queries.size} cached_items=${_pullRequests.value.size}")
                fetchPage(queries.associateWith { 1 }, username)
                loaded = true
                lastLoadedAtNanos = System.nanoTime()
                AppDiagnostics.record("pr-list", "scan_completed=true items=${_pullRequests.value.size} failures=${_failedRepositories.value.size}", result = DiagnosticResult.SUCCESS)
            } catch (cancelled: CancellationException) {
                AppDiagnostics.record("pr-list", "scan_cancelled=true pending=${pendingPages.size}", result = DiagnosticResult.CANCELLED)
                throw cancelled
            } catch (failure: Exception) {
                AppDiagnostics.record("pr-list", "scan_failed=true", DiagnosticLevel.WARN, error = failure)
                _error.value = "加载 PR 列表失败"
            } finally {
                _loading.value = false
            }
        }
    }

    private fun restorePages(pages: Map<PullRequestPageKey, List<PullRequest>>, username: String) {
        pages.forEach { (key, pulls) ->
            val scope = when {
                key.authors.equals(username, ignoreCase = true) && key.assignees == null -> PullRequestScope.CREATED
                key.assignees.equals(username, ignoreCase = true) && key.authors == null -> PullRequestScope.ASSIGNED
                else -> null
            }
            val state = PullRequestLoadState.values().firstOrNull { it.apiValue == key.state }
            if (scope != null && state != null && key.pageSize == PR_PAGE_SIZE) {
                queryPages.getOrPut(PullRequestQuery(key.repoPath, scope, state, key.updatedTimeBegin)) { linkedMapOf() }[key.page] = pulls
            }
        }
        val allQueries = queryPages.keys.filter { it.state == PullRequestLoadState.ALL && it.updatedTimeBegin == updatedTimeBegin }
        allQueries.forEach(::removeLegacyPages)
        publishPages()
    }

    private fun removeLegacyPages(query: PullRequestQuery) {
        queryPages.keys.removeAll {
            it.repoPath == query.repoPath && it.scope == query.scope &&
                (it.state != PullRequestLoadState.ALL || it.updatedTimeBegin != query.updatedTimeBegin)
        }
    }

    fun retryFailedRepositories() {
        if (!active || _loading.value || _loadingMore.value || failedPageByQuery.isEmpty()) return
        val failures = failedPageByQuery.values.toList()
        AppDiagnostics.record("pr-list", "retry_queries=${failures.size}", result = DiagnosticResult.START)
        val requests = failures.associate { failure ->
            PullRequestQuery(failure.repoPath, failure.scope, failure.state, updatedTimeBegin) to failure.page
        }.toMutableMap()
        forceRefreshPending = true
        _loadingMore.value = true
        loadJob = viewModelScope.launch {
            try {
                if (failures.any { it.repositoryUnavailable }) {
                    // 404 重试重新读目录，只查失败/新增路径，不重放其他成功仓库。
                    val paths = repository.getPullRequestRepoPaths(forceRefresh = true).toSet()
                    val retryPaths = (paths - repositoryPaths) +
                        failures.filter { it.repositoryUnavailable && it.repoPath in paths }.map { it.repoPath }
                    requests.keys.retainAll { it.repoPath in paths }
                    queriesForRepositories(retryPaths).forEach { requests[it] = 1 }
                    repositoryPaths = paths
                    queryPages.keys.retainAll { it.repoPath in paths }
                    failedPageByQuery.keys.retainAll { it.repoPath in paths }
                    queriesWithMore.retainAll { it.repoPath in paths }
                    nextPageByQuery.keys.retainAll { it.repoPath in paths }
                    pendingPages.keys.retainAll { it.repoPath in paths }
                    publishPages()
                    publishFailures()
                }
                fetchPage(requests, currentUsername)
                _error.value = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                AppDiagnostics.record("pr-list", "retry_failed=true", DiagnosticLevel.WARN, error = failure)
                _error.value = "重新读取 PR 仓库目录失败，请稍后重试"
            } finally {
                _loadingMore.value = false
            }
        }
    }

    fun loadMore() {
        if (!active || _loading.value || _loadingMore.value) return
        val requests = queriesWithMore.associateWith { query -> nextPageByQuery.getValue(query) }
        if (requests.isEmpty()) return
        _loadingMore.value = true
        loadJob = viewModelScope.launch {
            try {
                fetchPage(requests, currentUsername)
            } finally {
                _loadingMore.value = false
            }
        }
    }

    /** 账号导航层控制扫描生命周期；恢复后只续载取消前未完成的查询。 */
    fun setActive(value: Boolean, username: String = currentUsername) {
        if (active != value) AppDiagnostics.record("pr-list", "active=$value pending=${pendingPages.size}")
        val version = ++activeVersion
        active = value
        if (!value) {
            loadJob?.cancel()
            return
        }
        val previousJob = loadJob
        viewModelScope.launch {
            previousJob?.join()
            if (active && activeVersion == version) loadIfNeeded(username)
        }
    }

    private fun resumePendingPages() {
        _loadingMore.value = true
        loadJob = viewModelScope.launch {
            try {
                val requests = resultMutex.withLock { pendingPages.toMap() }
                fetchPage(requests, currentUsername)
                loaded = true
                lastLoadedAtNanos = System.nanoTime()
            } finally {
                _loadingMore.value = false
            }
        }
    }

    private suspend fun fetchPage(
        requests: Map<PullRequestQuery, Int>,
        username: String,
    ) {
        if (requests.isEmpty()) {
            updateHasMore()
            return
        }
        resultMutex.withLock { pendingPages.putAll(requests) }
        while (true) {
            val batch = resultMutex.withLock {
                // 先扫所有仓库的第一页，再逐轮读后续页；不重复查询开启/关闭状态。
                val firstPage = pendingPages.values.minOrNull()
                pendingPages.filterValues { it == firstPage }
            }
            if (batch.isEmpty()) break
            fetchBatch(batch, username)
        }
    }

    private suspend fun fetchBatch(
        requests: Map<PullRequestQuery, Int>,
        username: String,
    ) = coroutineScope {
        requests.map { (query, page) ->
            // 仓库层负责 IO 调度；在当前上下文按目录顺序排队，避免上游查询被后续仓库抢占。
            async {
                var fetchFailure: PullRequestRepositoryFailure? = null
                val pulls = try {
                    requestSemaphore.withPermit {
                        getPullsWithRateLimitHandling(query, page, username)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    AppDiagnostics.record("pr-list", "page_failed=true repository_ref=${AppDiagnostics.fingerprint(query.repoPath)} scope=${query.scope.name} page=$page", DiagnosticLevel.WARN, error = error)
                    fetchFailure = error.toPullRequestRepositoryFailure(query, page)
                    null
                }

                resultMutex.withLock {
                    currentCoroutineContext().ensureActive()
                    pendingPages.remove(query)
                    if (pulls == null) {
                        val failure = checkNotNull(fetchFailure)
                        failedPageByQuery[query] = failure
                        queriesWithMore.remove(query)
                        nextPageByQuery.remove(query)
                        if (failure.repositoryUnavailable) {
                            pendingPages.keys.removeAll { it.repoPath == query.repoPath }
                            queriesWithMore.removeAll { it.repoPath == query.repoPath }
                            nextPageByQuery.keys.removeAll { it.repoPath == query.repoPath }
                            queryPages.keys.removeAll { it.repoPath == query.repoPath }
                            publishPages()
                        }
                        if (failure.statusCode in listOf(401, 403, 404)) {
                            queryPages.remove(query)
                            publishPages()
                        }
                    } else {
                        AppDiagnostics.record("pr-list", "repository_ref=${AppDiagnostics.fingerprint(query.repoPath)} scope=${query.scope.name} page=$page items=${pulls.size}", result = DiagnosticResult.SUCCESS)
                        failedPageByQuery.remove(query)
                        if (pulls.size < PR_PAGE_SIZE) {
                            queriesWithMore.remove(query)
                            nextPageByQuery.remove(query)
                        } else {
                            queriesWithMore.add(query)
                            nextPageByQuery[query] = page + 1
                            pendingPages[query] = page + 1
                        }
                        if (page == 1) {
                            queryPages.remove(query)
                            removeLegacyPages(query)
                        }
                        queryPages.getOrPut(query) { linkedMapOf() }[page] = pulls
                        publishPages()
                    }
                    publishFailures()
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
            try {
                return repository.getPulls(
                    query.repoPath,
                    state = query.state.apiValue,
                    authors = username.takeIf { query.scope == PullRequestScope.CREATED },
                    assignees = username.takeIf { query.scope == PullRequestScope.ASSIGNED },
                    page = page,
                    pageSize = PR_PAGE_SIZE,
                    forceRefresh = forceRefreshPending,
                    updatedTimeBegin = query.updatedTimeBegin,
                )
            } catch (error: HttpException) {
                if (error.code() != HTTP_TOO_MANY_REQUESTS) throw error

                if (retriedAfterRateLimit) throw error
                retriedAfterRateLimit = true
            }
        }
    }

    private fun publishPages() {
        val items = linkedMapOf<String, PullRequestListItem>()
        val lowerBoundMillis = parseCnbTimestamp(updatedTimeBegin, TimeZone.getTimeZone("UTC"))?.time
        // 当前查询范围的页覆盖旧范围缓存；旧页只用于即时预览，绝不复用其页码。
        queryPages.entries.sortedBy {
            it.key.state == PullRequestLoadState.ALL && it.key.updatedTimeBegin == updatedTimeBegin
        }.forEach { (query, pages) ->
            pages.toSortedMap().values.flatten().filter { it.updatedSince(lowerBoundMillis) }.forEach { pull ->
                val item = PullRequestListItem(pull.targetRepoPath(query.repoPath), pull, setOf(query.scope))
                val previous = items[item.identity]
                items[item.identity] = item.copy(matchingScopes = previous?.matchingScopes.orEmpty() + query.scope)
            }
        }
        _pullRequests.value = items.values.sortedPullRequests()
    }

    private fun publishFailures() {
        _failedRepositories.value = failedPageByQuery.values
            .distinctBy(PullRequestRepositoryFailure::identity)
            .sortedWith(compareBy<PullRequestRepositoryFailure> { it.repoPath }.thenBy { it.scope.ordinal })
    }

    private fun queriesForRepositories(paths: Collection<String>): List<PullRequestQuery> =
        paths.flatMap { repoPath ->
            PullRequestScope.values().map { scope -> PullRequestQuery(repoPath, scope, PullRequestLoadState.ALL, updatedTimeBegin) }
        }

    private fun updateHasMore() {
        _hasMore.value = queriesWithMore.isNotEmpty()
    }
}

internal fun pullRequestFailureReason(failure: PullRequestRepositoryFailure): String =
    when (failure.kind) {
        BuildLoadFailureKind.HTTP -> when (failure.statusCode) {
            401 -> "身份验证失败（HTTP 401）"
            403 -> "没有访问该仓库的权限（HTTP 403）"
            404 -> "仓库不存在或暂无权限（HTTP 404），已暂停此仓库；重试将重新读取仓库目录"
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
    val unavailable = this as? PullRequestRepositoryUnavailableException
    val requestId = unavailable?.requestId ?: httpException?.response()?.headers()?.let { headers ->
        headers["X-Request-ID"] ?: headers["X-Trace-ID"]
    }.toSafeDiagnosticIdentifier()
    return PullRequestRepositoryFailure(
        repoPath = query.repoPath,
        scope = query.scope,
        page = page,
        kind = if (unavailable != null) BuildLoadFailureKind.HTTP else toBuildLoadFailureKind(),
        statusCode = if (unavailable != null) 404 else httpException?.code(),
        requestId = requestId,
        state = query.state,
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
private const val HTTP_TOO_MANY_REQUESTS = 429

private const val PR_LIST_FRESH_NANOS = 5 * 60_000_000_000L
