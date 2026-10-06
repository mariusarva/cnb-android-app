package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.*
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel

/**
 * 主界面数据 ViewModel：管理仓库、Issue、构建等列表数据。
 */
class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val repository: CNBApiRepository = (app as CNBApplication).apiRepository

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

    // Issue Tab
    private val _openIssues = MutableStateFlow<List<Issue>>(emptyList())
    val openIssues: StateFlow<List<Issue>> = _openIssues

    private val _closedIssues = MutableStateFlow<List<Issue>>(emptyList())
    val closedIssues: StateFlow<List<Issue>> = _closedIssues

    // 构建 Tab
    private val _builds = MutableStateFlow<List<Build>>(emptyList())
    val builds: StateFlow<List<Build>> = _builds

    private val _buildsLoading = MutableStateFlow(false)
    val buildsLoading: StateFlow<Boolean> = _buildsLoading

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private var buildRefreshJob: Job? = null

    init {
        refreshAll()
    }

    fun refreshAll() {
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            try {
                coroutineScope {
                    // 首页、仓库页和构建页共用同一次仓库列表请求，避免启动时重复请求几十页数据。
                    val repos = async(Dispatchers.IO) { repository.getMyRepos() }
                    val groups = async(Dispatchers.IO) { repository.getMyGroups() }
                    val stared = async(Dispatchers.IO) { repository.getMyStaredRepos() }
                    val openIssues = async(Dispatchers.IO) { repository.getMyIssues(state = "open") }
                    val closedIssues = async(Dispatchers.IO) { repository.getMyIssues(state = "closed") }

                    val repoList = repos.await()
                    _myRepos.value = repoList
                    _allRepos.value = repoList
                    _myGroups.value = groups.await()
                    _staredRepos.value = stared.await()
                    _openIssues.value = openIssues.await()
                    _closedIssues.value = closedIssues.await()
                }
            } catch (e: Exception) {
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
                _myRepos.value = repository.getMyRepos()
                _myGroups.value = repository.getMyGroups()
            } catch (e: Exception) {
                _error.value = e.message ?: "加载首页失败"
            } finally {
                _loading.value = false
            }
        }
    }

    fun refreshRepos() {
        viewModelScope.launch {
            try {
                _allRepos.value = repository.getMyRepos()
                _staredRepos.value = repository.getMyStaredRepos()
            } catch (e: Exception) {
                _error.value = e.message ?: "加载仓库失败"
            }
        }
    }

    fun refreshIssues() {
        viewModelScope.launch {
            try {
                _openIssues.value = repository.getMyIssues(state = "open")
                _closedIssues.value = repository.getMyIssues(state = "closed")
            } catch (e: Exception) {
                _error.value = e.message ?: "加载任务失败"
            }
        }
    }

    fun refreshBuilds() {
        if (buildRefreshJob?.isActive == true) return
        buildRefreshJob = viewModelScope.launch {
            _buildsLoading.value = true
            try {
                val repos = _myRepos.value.ifEmpty { repository.getMyRepos().also { _myRepos.value = it } }
                _builds.value = loadBuilds(repos)
            } catch (e: Exception) {
                _error.value = e.message ?: "加载构建失败"
            } finally {
                _buildsLoading.value = false
                buildRefreshJob = null
            }
        }
    }

    fun clearBuildCache() {
        repository.clearBuildCache()
    }

    private suspend fun loadBuilds(repos: List<Repo>): List<Build> {
        val requestSemaphore = Semaphore(4)
        val allBuilds = coroutineScope {
            repos.map { repo ->
                async(Dispatchers.IO) {
                    requestSemaphore.withPermit {
                        try {
                            repository.getRecentBuilds(repo.path, MAX_BUILD_ITEMS).map { build ->
                                if (build.displayRepoPath.isNullOrBlank()) {
                                    build.copy(repo_path = repo.path, repo_path_snake = null)
                                } else {
                                    build
                                }
                            }
                        } catch (error: Exception) {
                            AppDiagnostics.record(
                                "builds",
                                "读取构建记录失败 repo=${repo.path} error=${error::class.java.simpleName}",
                                DiagnosticLevel.WARN,
                            )
                            emptyList()
                        }
                    }
                }
            }.awaitAll().flatten()
        }
        return allBuilds
            .distinctBy { "${it.displayRepoPath}|${it.sn}|${it.displayTime}" }
            .sortedWith(compareByDescending<Build> { it.displayTime.orEmpty() }.thenByDescending { it.sn })
            .take(MAX_BUILD_ITEMS)
    }

    fun clearError() {
        _error.value = null
    }

    private companion object {
        const val MAX_BUILD_ITEMS = 100
    }
}
