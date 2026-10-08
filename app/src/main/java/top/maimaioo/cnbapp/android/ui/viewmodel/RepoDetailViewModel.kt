package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.*
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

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

    fun load(repoPath: String, isSecretRepository: Boolean = false) {
        if (currentRepoPath == repoPath &&
            _secretRepository.value == isSecretRepository &&
            (_repo.value != null || _secretRepository.value)
        ) return
        currentRepoPath = repoPath
        _secretRepository.value = isSecretRepository
        clearLoadedData()
        if (!repoDetailRequestsAllowed(_secretRepository.value)) {
            _loading.value = false
            _error.value = null
            return
        }
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            try {
                supervisorScope {
                    val repo = async { runCatching { repository.getRepo(repoPath) } }
                    val branches = async { runCatching { repository.getBranches(repoPath) } }
                    val tags = async { runCatching { repository.getTags(repoPath) } }
                    val commits = async { runCatching { repository.getCommits(repoPath) } }
                    val issues = async { runCatching { repository.getIssues(repoPath, state = "open") } }
                    val pulls = async { runCatching { repository.getPulls(repoPath) } }

                    repo.await().onSuccess { _repo.value = it }.onFailure(::recordFailure)
                    branches.await().onSuccess { _branches.value = it }.onFailure(::recordFailure)
                    tags.await().onSuccess { _tags.value = it }.onFailure(::recordFailure)
                    commits.await().onSuccess { _commits.value = it }.onFailure(::recordFailure)
                    issues.await().onSuccess { _issues.value = it }.onFailure(::recordFailure)
                    pulls.await().onSuccess { _pulls.value = it }.onFailure(::recordFailure)
                }
            } finally {
                _loading.value = false
            }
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
