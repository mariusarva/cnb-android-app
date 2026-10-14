package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.ContentItem
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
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

    private val _currentDir = MutableStateFlow("")
    val currentDir: StateFlow<String> = _currentDir

    private val _currentFile = MutableStateFlow<String?>(null)
    val currentFile: StateFlow<String?> = _currentFile

    private var currentRepoPath: String? = null
    private var currentRef: String? = null
    private var requestGeneration = 0L
    private var requestJob: Job? = null
    private val directoryCache = LinkedHashMap<String, List<ContentItem>>()

    /** 同一导航页面重新进入组合时继续浏览当前位置，不重新跳到路由起始目录。 */
    fun open(repoPath: String, ref: String?, path: String?) {
        if (currentRepoPath == repoPath && currentRef == ref) return
        loadDir(repoPath, ref, path)
    }

    fun loadDir(repoPath: String, ref: String?, path: String?) {
        selectRepository(repoPath, ref)
        val directory = path.orEmpty().trim('/')
        val generation = cancelRequest()
        _currentDir.value = directory
        _currentFile.value = null
        _fileContent.value = null
        _error.value = null
        directoryCache[directory]?.let {
            _items.value = it
            _loading.value = false
            return
        }
        _items.value = emptyList()
        _loading.value = true
        requestJob = viewModelScope.launch {
            try {
                val loaded = repository.getContents(repoPath, ref, directory.takeIf(String::isNotBlank))
                if (requestGeneration == generation) {
                    cacheDirectory(directory, loaded)
                    _items.value = loaded
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                AppDiagnostics.record("code", "operation_failed=true source=CodeBrowserViewModel", DiagnosticLevel.WARN, error = failure)
                if (requestGeneration == generation) _error.value = "加载目录失败，请稍后重试"
            } finally {
                if (requestGeneration == generation) _loading.value = false
            }
        }
    }

    fun loadFile(repoPath: String, ref: String?, path: String) {
        selectRepository(repoPath, ref)
        val generation = cancelRequest()
        _currentDir.value = path.substringBeforeLast('/', "")
        // 在请求开始时记录文件，即使尚未加载或加载失败，返回也只退出文件。
        _currentFile.value = path
        _fileContent.value = null
        _error.value = null
        _loading.value = true
        requestJob = viewModelScope.launch {
            try {
                val loaded = repository.getFileContent(repoPath, ref, path)
                if (requestGeneration == generation) _fileContent.value = loaded
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                AppDiagnostics.record("code", "operation_failed=true source=CodeBrowserViewModel", DiagnosticLevel.WARN, error = failure)
                if (requestGeneration == generation) _error.value = "加载文件失败，请稍后重试"
            } finally {
                if (requestGeneration == generation) _loading.value = false
            }
        }
    }

    /** 返回 true 表示已退回文件所属目录或父目录；仓库根目录由外部退出导航页面。 */
    fun navigateBack(): Boolean {
        val repoPath = currentRepoPath ?: return false
        val directory = _currentDir.value
        when {
            _currentFile.value != null -> loadDir(repoPath, currentRef, directory)
            directory.isNotBlank() -> loadDir(repoPath, currentRef, directory.substringBeforeLast('/', ""))
            else -> return false
        }
        return true
    }

    private fun selectRepository(repoPath: String, ref: String?) {
        if (currentRepoPath == repoPath && currentRef == ref) return
        cancelRequest()
        currentRepoPath = repoPath
        currentRef = ref
        directoryCache.clear()
    }

    private fun cancelRequest(): Long {
        ++requestGeneration
        requestJob?.cancel()
        requestJob = null
        return requestGeneration
    }

    private fun cacheDirectory(path: String, items: List<ContentItem>) {
        directoryCache.remove(path)
        directoryCache[path] = items
        if (directoryCache.size > 64) directoryCache.remove(directoryCache.keys.first())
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
