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
import kotlinx.coroutines.launch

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

    private var currentRepoPath: String? = null

    fun load(repoPath: String) {
        if (currentRepoPath == repoPath && _repo.value != null) return
        currentRepoPath = repoPath
        viewModelScope.launch {
            _loading.value = true
            try {
                _repo.value = repository.getRepo(repoPath)
                _branches.value = repository.getBranches(repoPath)
                _tags.value = repository.getTags(repoPath)
                _commits.value = repository.getCommits(repoPath)
                _issues.value = repository.getIssues(repoPath, state = "open")
                _pulls.value = repository.getPulls(repoPath)
            } catch (e: Exception) {
                _error.value = e.message ?: "加载仓库失败"
            } finally {
                _loading.value = false
            }
        }
    }

    fun refresh() {
        currentRepoPath?.let { load(it) }
    }

    fun clearError() {
        _error.value = null
    }
}

class RepoDetailViewModelFactory(
    private val app: CNBApplication
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return RepoDetailViewModel(app) as T
    }
}
