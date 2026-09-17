package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.Issue
import top.maimaioo.cnbapp.android.data.model.Note
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Issue 详情 ViewModel。
 */
class IssueDetailViewModel(app: Application) : AndroidViewModel(app) {

    private val repository: CNBApiRepository = (app as CNBApplication).apiRepository

    private val _issue = MutableStateFlow<Issue?>(null)
    val issue: StateFlow<Issue?> = _issue

    private val _comments = MutableStateFlow<List<Note>>(emptyList())
    val comments: StateFlow<List<Note>> = _comments

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    fun load(repoPath: String, number: Int) {
        viewModelScope.launch {
            _loading.value = true
            try {
                _issue.value = repository.getIssue(repoPath, number)
                _comments.value = repository.getIssueComments(repoPath, number)
            } catch (e: Exception) {
                _error.value = e.message ?: "加载 Issue 失败"
            } finally {
                _loading.value = false
            }
        }
    }

    fun addComment(repoPath: String, number: Int, body: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                repository.createIssueComment(repoPath, number, body)
                _comments.value = repository.getIssueComments(repoPath, number)
                onDone()
            } catch (e: Exception) {
                _error.value = e.message ?: "评论失败"
            }
        }
    }

    fun clearError() {
        _error.value = null
    }
}

class IssueDetailViewModelFactory(
    private val app: CNBApplication
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return IssueDetailViewModel(app) as T
    }
}
