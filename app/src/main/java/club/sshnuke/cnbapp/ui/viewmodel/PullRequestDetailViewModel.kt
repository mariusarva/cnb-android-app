package club.sshnuke.cnbapp.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import club.sshnuke.cnbapp.CNBApplication
import club.sshnuke.cnbapp.data.model.ChangedFile
import club.sshnuke.cnbapp.data.model.Commit
import club.sshnuke.cnbapp.data.model.Note
import club.sshnuke.cnbapp.data.model.PullRequest
import club.sshnuke.cnbapp.repository.CNBApiRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * PR 详情 ViewModel。
 */
class PullRequestDetailViewModel(app: Application) : AndroidViewModel(app) {

    private val repository: CNBApiRepository = (app as CNBApplication).apiRepository

    private val _pr = MutableStateFlow<PullRequest?>(null)
    val pr: StateFlow<PullRequest?> = _pr

    private val _commits = MutableStateFlow<List<Commit>>(emptyList())
    val commits: StateFlow<List<Commit>> = _commits

    private val _files = MutableStateFlow<List<ChangedFile>>(emptyList())
    val files: StateFlow<List<ChangedFile>> = _files

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    fun load(repoPath: String, number: Int) {
        viewModelScope.launch {
            _loading.value = true
            try {
                _pr.value = repository.getPull(repoPath, number)
                _commits.value = repository.getPullCommits(repoPath, number)
                _files.value = repository.getPullFiles(repoPath, number)
            } catch (e: Exception) {
                _error.value = e.message ?: "加载 PR 失败"
            } finally {
                _loading.value = false
            }
        }
    }

    fun clearError() {
        _error.value = null
    }
}

class PullRequestDetailViewModelFactory(
    private val app: CNBApplication
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return PullRequestDetailViewModel(app) as T
    }
}
