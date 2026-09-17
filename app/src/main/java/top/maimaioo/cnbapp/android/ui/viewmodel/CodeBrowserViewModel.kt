package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.ContentItem
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * 代码浏览 ViewModel：管理文件树与文件内容。
 */
class CodeBrowserViewModel(app: Application) : AndroidViewModel(app) {

    private val repository: CNBApiRepository = (app as CNBApplication).apiRepository

    private val _items = MutableStateFlow<List<ContentItem>>(emptyList())
    val items: StateFlow<List<ContentItem>> = _items

    private val _fileContent = MutableStateFlow<String?>(null)
    val fileContent: StateFlow<String?> = _fileContent

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    fun loadDir(repoPath: String, ref: String?, path: String?) {
        viewModelScope.launch {
            _loading.value = true
            _fileContent.value = null
            try {
                _items.value = repository.getContents(repoPath, ref, path)
            } catch (e: Exception) {
                _error.value = e.message ?: "加载目录失败"
            } finally {
                _loading.value = false
            }
        }
    }

    fun loadFile(repoPath: String, ref: String?, path: String) {
        viewModelScope.launch {
            _loading.value = true
            _items.value = emptyList()
            try {
                val refWithPath = if (ref.isNullOrBlank()) path else "$ref/$path"
                _fileContent.value = repository.getRawFile(repoPath, refWithPath)
            } catch (e: Exception) {
                _error.value = e.message ?: "加载文件失败"
            } finally {
                _loading.value = false
            }
        }
    }

    fun clearError() {
        _error.value = null
    }
}

class CodeBrowserViewModelFactory(
    private val app: CNBApplication
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return CodeBrowserViewModel(app) as T
    }
}
