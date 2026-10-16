package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.*
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import top.maimaioo.cnbapp.android.repository.IssueLists
import top.maimaioo.cnbapp.android.repository.IssueListsLoader
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.update
import top.maimaioo.cnbapp.android.repository.RecentBuildsLoader
import top.maimaioo.cnbapp.android.repository.BuildLoadFailure
import top.maimaioo.cnbapp.android.repository.isActiveBuildStatus
import top.maimaioo.cnbapp.android.repository.visibleBuildRepositoryPaths

/**
 * 主界面数据 ViewModel：管理仓库、Issue、构建等列表数据。
 */
class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val repository: CNBApiRepository = (app as CNBApplication).apiRepository
    private val recentBuildsLoader = RecentBuildsLoader(repository::getRecentBuilds)
    private val issueListsLoader = IssueListsLoader(repository::getMyAssignedIssues, repository::getMyCreatedIssues)

    // 首页数据
    private val _myRepos = MutableStateFlow<List<Repo>>(emptyList())
    val myRepos: StateFlow<List<Repo>> = _myRepos

    private val _myGroups = MutableStateFlow<List<Group>>(emptyList())
    val myGroups: StateFlow<List<Group>> = _myGroups

    private val _staredRepos = MutableStateFlow<List<Repo>>(emptyList())
    val staredRepos: StateFlow<List<Repo>> = _staredRepos

    // 仓库 Tab
    private val _allRepos = MutableStateFlow<List<Repo>>(emptyList())
    val allRepos: StateFlow<List<Repo>> = _allRepos

    private val _reposLoading = MutableStateFlow(false)
    val reposLoading: StateFlow<Boolean> = _reposLoading
    private val _reposError = MutableStateFlow<String?>(null)
    val reposError: StateFlow<String?> = _reposError
    private val _reposCanRetry = MutableStateFlow(true)
    val reposCanRetry: StateFlow<Boolean> = _reposCanRetry
    private var reposRefreshJob: Job? = null

    // Issue Tab
    private val _assignedOpenIssues = MutableStateFlow<List<Issue>>(emptyList())
    val assignedOpenIssues: StateFlow<List<Issue>> = _assignedOpenIssues

    private val _assignedClosedIssues = MutableStateFlow<List<Issue>>(emptyList())
    val assignedClosedIssues: StateFlow<List<Issue>> = _assignedClosedIssues

    private val _createdOpenIssues = MutableStateFlow<List<Issue>>(emptyList())
    val createdOpenIssues: StateFlow<List<Issue>> = _createdOpenIssues

    private val _createdClosedIssues = MutableStateFlow<List<Issue>>(emptyList())
    val createdClosedIssues: StateFlow<List<Issue>> = _createdClosedIssues

    private val _issuesRefreshing = MutableStateFlow(false)
    val issuesRefreshing: StateFlow<Boolean> = _issuesRefreshing

    private val _issuesError = MutableStateFlow<String?>(null)
    val issuesError: StateFlow<String?> = _issuesError

    // 构建 Tab
    private val _builds = MutableStateFlow<List<Build>>(emptyList())
    val builds: StateFlow<List<Build>> = _builds

    private val _buildsLoading = MutableStateFlow(false)
    val buildsLoading: StateFlow<Boolean> = _buildsLoading

    private val _buildsError = MutableStateFlow<String?>(null)
    val buildsError: StateFlow<String?> = _buildsError

    private val _buildsFailures = MutableStateFlow<List<BuildLoadFailure>>(emptyList())
    val buildsFailures: StateFlow<List<BuildLoadFailure>> = _buildsFailures

    private val _buildsUpdatedAt = MutableStateFlow<Long?>(null)
    val buildsUpdatedAt: StateFlow<Long?> = _buildsUpdatedAt

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private var buildRefreshJob: Job? = null
    private var buildRefreshGeneration = 0L
    private var activeStatusRefreshJob: Job? = null
    private var activeStatusRefreshGeneration = 0L
    private var issueRefreshJob: Job? = null

    init {
        refreshAll()
    }

    fun refreshAll() {
        refreshRepos(forceRefresh = false)
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            try {
                coroutineScope {
                    // 仓库有独立加载任务，组织、Star 或 Issue 失败不能取消仓库读取。
                    val groups = async(Dispatchers.IO) { repository.getMyGroups() }
                    val stared = async(Dispatchers.IO) { repository.getMyStaredRepos() }
                    val issueLists = async { loadIssueLists() }

                    _myGroups.value = groups.await()
                    _staredRepos.value = stared.await()
                    issueLists.await()
                    reposRefreshJob?.join()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppDiagnostics.record("main-data", "operation_failed=true source=MainViewModel", DiagnosticLevel.WARN, error = e)
                _error.value = e.message ?: "加载主界面数据失败"
            } finally {
                _loading.value = false
            }
        }
    }

    fun refreshHome() {
        viewModelScope.launch {
            _loading.value = true
            try {
                repository.getMyRepos().also { _myRepos.value = it; _allRepos.value = it }
                _myGroups.value = repository.getMyGroups()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppDiagnostics.record("main-data", "operation_failed=true source=MainViewModel", DiagnosticLevel.WARN, error = e)
                _error.value = e.message ?: "加载首页失败"
            } finally {
                _loading.value = false
            }
        }
    }

    fun refreshRepos(forceRefresh: Boolean = true) {
        if (_reposLoading.value || !_reposCanRetry.value) return
        _reposLoading.value = true
        _reposError.value = null
        reposRefreshJob = viewModelScope.launch {
            try {
                val repos = repository.getMyRepos(forceRefresh)
                _allRepos.value = repos
                _myRepos.value = repos
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppDiagnostics.record("main-data", "operation_failed=true source=MainViewModel", DiagnosticLevel.WARN, error = e)
                _reposError.value = repositoryLoadError(e)
                if (e is retrofit2.HttpException && e.code() in setOf(401, 403)) {
                    _allRepos.value = emptyList()
                    _myRepos.value = emptyList()
                }
                repositoryRetryDelay(e)?.let { waitMillis ->
                    _reposCanRetry.value = false
                    viewModelScope.launch {
                        kotlinx.coroutines.delay(waitMillis)
                        _reposCanRetry.value = true
                    }
                }
            } finally {
                _reposLoading.value = false
            }
        }
    }

    fun refreshIssues() {
        if (_loading.value || issueRefreshJob?.isActive == true) return
        issueRefreshJob = viewModelScope.launch {
            _issuesRefreshing.value = true
            _issuesError.value = null
            try {
                loadIssueLists()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppDiagnostics.record("main-data", "operation_failed=true source=MainViewModel", DiagnosticLevel.WARN, error = e)
                _issuesError.value = e.message ?: "加载 Issue 失败"
            } finally {
                _issuesRefreshing.value = false
                issueRefreshJob = null
            }
        }
    }

    private suspend fun loadIssueLists() {
        val previous = IssueLists(
            assignedOpen = _assignedOpenIssues.value,
            assignedClosed = _assignedClosedIssues.value,
            createdOpen = _createdOpenIssues.value,
            createdClosed = _createdClosedIssues.value,
        )
        issueListsLoader.load(previous).collect(::updateIssueLists)
    }

    private fun updateIssueLists(issues: IssueLists) {
        _assignedOpenIssues.value = issues.assignedOpen
        _assignedClosedIssues.value = issues.assignedClosed
        _createdOpenIssues.value = issues.createdOpen
        _createdClosedIssues.value = issues.createdClosed
        _issuesError.value = null
    }

    fun refreshBuilds(retryFailedOnly: Boolean = false) {
        if (buildRefreshJob?.isActive == true) return
        val failedRepoPaths = _buildsFailures.value.mapTo(linkedSetOf()) { it.repoPath }
        val refreshGeneration = ++buildRefreshGeneration
        buildRefreshJob = viewModelScope.launch {
            _buildsLoading.value = true
            _buildsError.value = null
            _buildsFailures.value = emptyList()
            try {
                val repos = _myRepos.value.ifEmpty { repository.getMyRepos().also { _myRepos.value = it } }
                // 密钥仓库仅支持 Web 访问，不请求构建接口；仓库列表本身仍保留它。
                val repoPaths = visibleBuildRepositoryPaths(repos)
                val cached = repository.getCachedRecentBuilds(repoPaths)
                if (_builds.value.isEmpty() && cached.builds.isNotEmpty()) {
                    _builds.value = cached.builds
                    _buildsUpdatedAt.value = cached.updatedAtMillis
                }
                val pathsToLoad = if (retryFailedOnly && failedRepoPaths.isNotEmpty()) {
                    repoPaths.filter(failedRepoPaths::contains)
                } else {
                    repoPaths
                }
                recentBuildsLoader.load(repoPaths, _builds.value, refreshRepoPaths = pathsToLoad).collect { snapshot ->
                    if (refreshGeneration != buildRefreshGeneration) return@collect
                    _builds.value = snapshot.builds
                    _buildsFailures.value = snapshot.failedRepositories
                    _buildsError.value = buildLoadErrorMessage(snapshot)
                    if (snapshot.completedRepos > snapshot.failedRepos) {
                        _buildsUpdatedAt.value = System.currentTimeMillis()
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (e: Exception) {
                AppDiagnostics.record("main-data", "operation_failed=true source=MainViewModel", DiagnosticLevel.WARN, error = e)
                if (refreshGeneration == buildRefreshGeneration) {
                    _buildsError.value = buildLoadRequestErrorMessage(e)
                }
            } finally {
                if (refreshGeneration == buildRefreshGeneration) {
                    _buildsLoading.value = false
                    buildRefreshJob = null
                }
            }
        }
    }

    /** 活跃构建按 ID 逐个刷新状态，已结束构建不再参与定时轮询。 */
    fun refreshActiveBuildStatuses() {
        if (activeStatusRefreshJob?.isActive == true) return
        val activeBuilds = _builds.value.filter { isActiveBuildStatus(it.status) }
        if (activeBuilds.isEmpty()) return

        val refreshGeneration = ++activeStatusRefreshGeneration
        activeStatusRefreshJob = viewModelScope.launch {
            try {
                val semaphore = Semaphore(ACTIVE_BUILD_STATUS_CONCURRENCY)
                val refreshed = coroutineScope {
                    activeBuilds.map { build ->
                        async(Dispatchers.IO) {
                            try {
                                semaphore.withPermit { repository.refreshBuildStatus(build) }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                null
                            }
                        }
                    }.awaitAll().filterNotNull()
                }
                if (refreshGeneration != activeStatusRefreshGeneration || refreshed.isEmpty()) return@launch

                val refreshedById = refreshed.associateBy { it.displayRepoPath to it.sn }
                _builds.update { current ->
                    current.map { build ->
                        refreshedById[build.displayRepoPath to build.sn]
                            ?.takeIf { isActiveBuildStatus(build.status) }
                            ?.let { latest ->
                                build.copy(status = latest.status, pipeline_statuses = latest.pipeline_statuses)
                            } ?: build
                    }
                }
                _buildsUpdatedAt.value = System.currentTimeMillis()
            } finally {
                if (refreshGeneration == activeStatusRefreshGeneration) activeStatusRefreshJob = null
            }
        }
    }

    fun clearBuildCache() {
        buildRefreshGeneration++
        buildRefreshJob?.cancel()
        buildRefreshJob = null
        activeStatusRefreshGeneration++
        activeStatusRefreshJob?.cancel()
        activeStatusRefreshJob = null
        repository.clearBuildCache()
        _builds.value = emptyList()
        _buildsFailures.value = emptyList()
        _buildsError.value = null
        _buildsUpdatedAt.value = null
        refreshBuilds()
    }

    fun clearError() {
        _error.value = null
    }

    private companion object {
        const val ACTIVE_BUILD_STATUS_CONCURRENCY = 4
    }
}
