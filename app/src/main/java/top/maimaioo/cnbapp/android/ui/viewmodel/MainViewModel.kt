package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.*
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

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

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    init {
        refreshAll()
    }

    fun refreshAll() {
        refreshHome()
        refreshRepos()
        refreshIssues()
        refreshBuilds()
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
        viewModelScope.launch {
            try {
                val repos = repository.getMyRepos()
                val allBuilds = mutableListOf<Build>()
                // 简单起见，只取前几个仓库的构建记录
                for (repo in repos.take(3)) {
                    runCatching { allBuilds.addAll(repository.getBuildLogs(repo.path)) }
                }
                _builds.value = allBuilds
            } catch (e: Exception) {
                _error.value = e.message ?: "加载构建失败"
            }
        }
    }

    fun clearError() {
        _error.value = null
    }
}
