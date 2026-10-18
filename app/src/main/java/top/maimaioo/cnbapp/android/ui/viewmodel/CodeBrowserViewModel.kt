package top.maimaioo.cnbapp.android.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.Branch
import top.maimaioo.cnbapp.android.data.model.ContentItem
import top.maimaioo.cnbapp.android.data.model.RepositoryFile
import top.maimaioo.cnbapp.android.data.model.Tag
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import top.maimaioo.cnbapp.android.repository.CNBApiRepository

data class CodeBrowserState(
    val ref: String? = null,
    val defaultBranch: String? = null,
    val directory: String = "",
    val file: String? = null,
    val items: List<ContentItem> = emptyList(),
    val preview: RepositoryFile? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val canRetry: Boolean = true,
    val ready: Boolean = false,
    val secret: Boolean = false,
)

/** 在代码页内切换分支/标签；切换时取消旧读取并回到根目录，避免混用文件和缓存。 */
class CodeBrowserViewModel(private val repository: CNBApiRepository) : ViewModel() {
    private val mutableState = MutableStateFlow(CodeBrowserState())
    val state: StateFlow<CodeBrowserState> = mutableState
    private var currentRepoPath: String? = null
    private var initialRef: String? = null
    private var initialPath: String? = null
    private var generation = 0L
    private var requestJob: Job? = null
    private var cooldownJob: Job? = null
    private val directoryCache = LinkedHashMap<String, List<ContentItem>>()
    private val branchLoader = RepositoryPageLoader(viewModelScope, Branch::name, { page, force ->
        repository.getBranches(requireNotNull(currentRepoPath), page = page, forceRefresh = force)
    })
    val branches: StateFlow<RepositoryPageState<Branch>> = branchLoader.state
    private val tagLoader = RepositoryPageLoader(viewModelScope, Tag::name, { page, force ->
        repository.getTags(requireNotNull(currentRepoPath), page = page, forceRefresh = force)
    })
    val tags: StateFlow<RepositoryPageState<Tag>> = tagLoader.state

    /** 路由只用于首次打开，重组和返回后保留用户已经选择的分支与目录。 */
    fun open(repoPath: String, ref: String?, path: String?) {
        if (currentRepoPath == repoPath) return
        clear()
        currentRepoPath = repoPath
        initialRef = ref
        initialPath = path
        mutableState.value = CodeBrowserState(ref = ref, directory = path.orEmpty())
        loadRepository()
    }

    /** 元数据失去访问权限或识别为 Secret 时，取消代码读取并清空旧内容。 */
    fun clear() {
        cancelRequest()
        cooldownJob?.cancel()
        branchLoader.clear()
        tagLoader.clear()
        directoryCache.clear()
        currentRepoPath = null
        initialRef = null
        initialPath = null
        mutableState.value = CodeBrowserState()
    }

    private fun loadRepository() {
        val repoPath = currentRepoPath ?: return
        if (repository.getCachedRepo(repoPath)?.isSecretRepository == true) {
            mutableState.value = CodeBrowserState(secret = true)
            return
        }
        val expectedGeneration = cancelRequest()
        mutableState.value = state.value.copy(loading = true, error = null)
        requestJob = viewModelScope.launch {
            try {
                val repo = repository.getRepo(repoPath)
                if (expectedGeneration != generation) return@launch
                if (repo.isSecretRepository) {
                    mutableState.value = CodeBrowserState(secret = true)
                } else {
                    val defaultBranch = if (initialRef == null) repository.getDefaultBranch(repoPath)
                        else repository.getCachedDefaultBranch(repoPath)
                    if (expectedGeneration != generation) return@launch
                    mutableState.value = state.value.copy(
                        ref = initialRef ?: defaultBranch,
                        defaultBranch = defaultBranch,
                        loading = false,
                        ready = true,
                    )
                    loadDir(initialPath)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                onFailure(failure, expectedGeneration)
            } finally {
                if (expectedGeneration == generation) mutableState.value = state.value.copy(loading = false)
            }
        }
    }

    fun openRefs(showTags: Boolean) {
        if (!state.value.ready || state.value.secret) return
        if (showTags) tagLoader.loadInitial() else branchLoader.loadInitial()
    }

    fun loadMoreRefs(showTags: Boolean) {
        if (showTags) tagLoader.loadMore() else branchLoader.loadMore()
    }

    fun retryRefs(showTags: Boolean) {
        if (showTags) tagLoader.retry() else branchLoader.retry()
    }

    fun selectRef(ref: String) {
        if (!state.value.ready || state.value.secret || !state.value.canRetry || state.value.ref == ref) return
        cancelRequest()
        directoryCache.clear()
        mutableState.value = state.value.copy(ref = ref)
        loadDir(null)
    }

    fun loadDir(path: String?) {
        if (!state.value.ready || state.value.secret || !state.value.canRetry) return
        val directory = path.orEmpty().trim('/')
        val cached = directoryCache[directory]
        cancelRequest()
        mutableState.value = state.value.copy(directory = directory, file = null, preview = null,
            items = cached.orEmpty(), loading = false, error = null)
        if (cached == null) readContent()
    }

    fun loadFile(path: String) {
        if (!state.value.ready || state.value.secret || !state.value.canRetry) return
        cancelRequest()
        mutableState.value = state.value.copy(directory = path.substringBeforeLast('/', ""), file = path,
            preview = null, items = emptyList(), error = null)
        readContent()
    }

    fun retry() {
        if (state.value.loading || !state.value.canRetry || state.value.secret) return
        if (!state.value.ready) loadRepository() else readContent()
    }

    /** 刷新当前分支下的文件或目录，并让返回时重新读取已变动的目录。 */
    fun refresh() {
        if (state.value.loading || !state.value.canRetry || state.value.secret) return
        directoryCache.clear()
        if (!state.value.ready) loadRepository() else readContent()
    }

    private fun readContent() {
        val repoPath = currentRepoPath ?: return
        val ref = state.value.ref
        val directory = state.value.directory
        val file = state.value.file
        val expectedGeneration = cancelRequest()
        mutableState.value = state.value.copy(loading = true, error = null)
        requestJob = viewModelScope.launch {
            try {
                if (file == null) {
                    val items = repository.getContents(repoPath, ref, directory.takeIf(String::isNotBlank))
                    if (expectedGeneration != generation) return@launch
                    directoryCache.remove(directory)
                    directoryCache[directory] = items
                    if (directoryCache.size > 64) directoryCache.remove(directoryCache.keys.first())
                    mutableState.value = state.value.copy(items = items)
                } else {
                    val preview = repository.getFilePreview(repoPath, ref, file)
                    if (expectedGeneration == generation) mutableState.value = state.value.copy(preview = preview)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                onFailure(failure, expectedGeneration)
            } finally {
                if (expectedGeneration == generation) mutableState.value = state.value.copy(loading = false)
            }
        }
    }

    private fun onFailure(failure: Exception, expectedGeneration: Long) {
        if (expectedGeneration != generation) return
        AppDiagnostics.record("code", "content_load_failed=true", DiagnosticLevel.WARN, error = failure)
        directoryCache.clear()
        val waitMillis = repositoryRetryDelay(failure)
        mutableState.value = state.value.copy(error = repositoryLoadError(failure), canRetry = waitMillis == null)
        if (waitMillis != null) cooldownJob = viewModelScope.launch {
            delay(waitMillis)
            if (expectedGeneration == generation) mutableState.value = state.value.copy(canRetry = true)
        }
    }

    /** 文件返回所属目录，子目录返回父目录；根目录交由导航退出。 */
    fun navigateBack(): Boolean {
        if (!state.value.ready || state.value.secret) return false
        val directory = state.value.directory
        val target = when {
            state.value.file != null -> directory
            directory.isNotBlank() -> directory.substringBeforeLast('/', "")
            else -> return false
        }
        // 冷却期间仍可退回目录，但不发起新读取，也不取消冷却计时。
        if (!state.value.canRetry) {
            mutableState.value = state.value.copy(directory = target, file = null, preview = null, items = emptyList())
        } else loadDir(target)
        return true
    }

    private fun cancelRequest(): Long {
        generation++
        requestJob?.cancel()
        requestJob = null
        return generation
    }

    override fun onCleared() {
        cooldownJob?.cancel()
        branchLoader.clear()
        tagLoader.clear()
        super.onCleared()
    }
}

class CodeBrowserViewModelFactory(private val app: CNBApplication) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = CodeBrowserViewModel(app.apiRepository) as T
}
