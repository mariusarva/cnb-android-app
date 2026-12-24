package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import retrofit2.HttpException
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.*
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel

enum class RepositoryTab(val label: String) {
    CODE("代码"), COMMITS("提交"), ISSUES("Issue"), PULLS("PR"), RELEASES("发布"),
}

/** 先核实仓库访问边界，再按当前标签读取；各分页独立保留内容与错误。 */
class RepoDetailViewModel(app: Application) : AndroidViewModel(app) {
    private val repository = (app as CNBApplication).apiRepository
    private val _repo = MutableStateFlow<Repo?>(null)
    val repo: StateFlow<Repo?> = _repo
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error
    private val _canRetry = MutableStateFlow(true)
    val canRetry: StateFlow<Boolean> = _canRetry
    private val _secretRepository = MutableStateFlow(false)
    val secretRepository: StateFlow<Boolean> = _secretRepository

    private var currentRepoPath: String? = null
    private var generation = 0L
    private var overviewJob: Job? = null
    private var cooldownJob: Job? = null
    private var selectedTab = RepositoryTab.CODE
    private var issueFilter = "open"
    private var pullFilter = "open"
    private var issuesDirty = false
    private val _commitRef = MutableStateFlow<String?>(null)
    val commitRef: StateFlow<String?> = _commitRef
    private val _releases = MutableStateFlow<List<CnbRelease>?>(null)
    val releases: StateFlow<List<CnbRelease>?> = _releases
    private val _releasesLoading = MutableStateFlow(false)
    val releasesLoading: StateFlow<Boolean> = _releasesLoading
    private val _releasesError = MutableStateFlow<String?>(null)
    val releasesError: StateFlow<String?> = _releasesError

    private val commitLoader = RepositoryPageLoader(viewModelScope, Commit::id, { page, force ->
        val repoPath = requireNotNull(currentRepoPath)
        val ref = _commitRef.value ?: repository.getDefaultBranch(repoPath)
        currentCoroutineContext().ensureActive()
        if (_commitRef.value == null) {
            _commitRef.value = ref
            _repo.value = _repo.value?.copy(default_branch = ref)
        }
        repository.getCommits(repoPath, ref = ref, page = page, forceRefresh = force)
    })
    val commits: StateFlow<RepositoryPageState<Commit>> = commitLoader.state
    private val branchLoader = RepositoryPageLoader(viewModelScope, Branch::name, { page, force ->
        repository.getBranches(requireNotNull(currentRepoPath), page = page, forceRefresh = force)
    })
    val branches: StateFlow<RepositoryPageState<Branch>> = branchLoader.state
    private val issueLoaders = mutableMapOf<String, RepositoryPageLoader<Issue>>()
    private val pullLoaders = mutableMapOf<String, RepositoryPageLoader<PullRequest>>()

    private fun issueLoader(state: String) = issueLoaders.getOrPut(state) {
        RepositoryPageLoader(viewModelScope, Issue::number, { page, force ->
            repository.getIssues(requireNotNull(currentRepoPath), state = state, page = page, forceRefresh = force)
        })
    }

    private fun pullLoader(state: String) = pullLoaders.getOrPut(state) {
        RepositoryPageLoader(viewModelScope, PullRequest::number, { page, force ->
            // 继续共用协作列表的分页缓存与限流队列，不创建独立 PR 请求通道。
            repository.getPulls(requireNotNull(currentRepoPath), state = state, page = page, forceRefresh = force)
        })
    }

    fun issues(state: String): StateFlow<RepositoryPageState<Issue>> = issueLoader(state).state
    fun pulls(state: String): StateFlow<RepositoryPageState<PullRequest>> = pullLoader(state).state

    fun load(repoPath: String, isSecretRepository: Boolean = false) {
        if (currentRepoPath == repoPath) return
        generation++
        overviewJob?.cancel()
        cooldownJob?.cancel()
        clearPages()
        currentRepoPath = repoPath
        _secretRepository.value = isSecretRepository
        _repo.value = if (isSecretRepository) null else repository.getCachedRepo(repoPath)
        _commitRef.value = repository.getCachedDefaultBranch(repoPath)
        _secretRepository.value = isSecretRepository || _repo.value?.isSecretRepository == true
        _error.value = null
        _loading.value = false
        _canRetry.value = true
        issuesDirty = false
        if (!_secretRepository.value) loadOverview(false)
    }

    fun selectTab(tab: RepositoryTab, issues: String = "open", pulls: String = "open") {
        selectedTab = tab
        issueFilter = issues
        pullFilter = pulls
        loadSelectedPage()
    }

    /** 分支改变时重置提交游标并取消旧请求；限流冷却中不能通过切换绕过等待。 */
    fun selectCommitRef(ref: String) {
        if (_repo.value == null || _secretRepository.value || !commits.value.canRetry || _commitRef.value == ref) return
        commitLoader.clear()
        _commitRef.value = ref
        if (selectedTab == RepositoryTab.COMMITS) commitLoader.loadInitial()
    }

    fun openCommitBranches() {
        if (_repo.value != null && !_secretRepository.value) branchLoader.loadInitial()
    }

    fun loadMoreCommitBranches() = branchLoader.loadMore()
    fun retryCommitBranches() = branchLoader.retry()

    private fun loadSelectedPage() {
        if (_repo.value == null || _secretRepository.value) return
        when (selectedTab) {
            RepositoryTab.CODE -> Unit
            RepositoryTab.COMMITS -> commitLoader.loadInitial()
            RepositoryTab.ISSUES -> {
                if (issuesDirty) {
                    issuesDirty = false
                    issueLoaders.values.forEach { it.clear() }
                    issueLoader(issueFilter).refresh()
                } else issueLoader(issueFilter).loadInitial()
            }
            RepositoryTab.PULLS -> pullLoader(pullFilter).loadInitial()
            RepositoryTab.RELEASES -> if (_releases.value == null) loadReleases(false)
        }
    }

    /** 返回仓库时仅让 Issue 失效；用户打开该标签时再同步，不重读其他标签。 */
    fun refreshIssues(repoPath: String) {
        if (repoPath != currentRepoPath || _secretRepository.value) return
        issuesDirty = true
        if (selectedTab == RepositoryTab.ISSUES) loadSelectedPage()
    }

    fun refresh() {
        if (_repo.value == null) loadOverview(true)
        else if (!_secretRepository.value) when (selectedTab) {
            RepositoryTab.CODE -> Unit
            RepositoryTab.COMMITS -> commitLoader.refresh()
            RepositoryTab.ISSUES -> issueLoader(issueFilter).refresh()
            RepositoryTab.PULLS -> pullLoader(pullFilter).refresh()
            RepositoryTab.RELEASES -> loadReleases(true)
        }
    }

    /** 仓库信息面板独立刷新元数据，不改变当前标签与筛选条件。 */
    fun refreshInfo() = loadOverview(true)

    fun loadMore() {
        if (_repo.value == null || _secretRepository.value) return
        when (selectedTab) {
            RepositoryTab.CODE -> Unit
            RepositoryTab.COMMITS -> commitLoader.loadMore()
            RepositoryTab.ISSUES -> issueLoader(issueFilter).loadMore()
            RepositoryTab.PULLS -> pullLoader(pullFilter).loadMore()
            RepositoryTab.RELEASES -> Unit
        }
    }

    fun retry() {
        if (_secretRepository.value) return
        if (_repo.value == null) loadOverview(true)
        else when (selectedTab) {
            RepositoryTab.CODE -> Unit
            RepositoryTab.COMMITS -> commitLoader.retry()
            RepositoryTab.ISSUES -> issueLoader(issueFilter).retry()
            RepositoryTab.PULLS -> pullLoader(pullFilter).retry()
            RepositoryTab.RELEASES -> loadReleases(true)
        }
    }

    private fun loadReleases(forceRefresh: Boolean = false) {
        if (_repo.value == null || _secretRepository.value) return
        if (_releasesLoading.value) return
        val repoPath = requireNotNull(currentRepoPath)
        _releasesLoading.value = true
        _releasesError.value = null
        viewModelScope.launch {
            try {
                _releases.value = repository.getReleases(repoPath)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                AppDiagnostics.record("repository", "releases_load_failed=true", DiagnosticLevel.WARN, error = failure)
                _releasesError.value = repositoryLoadError(failure)
            } finally {
                _releasesLoading.value = false
            }
        }
    }

    fun retryReleases() = loadReleases(true)

    private fun loadOverview(forceRefresh: Boolean) {
        val repoPath = currentRepoPath ?: return
        if (!repoDetailRequestsAllowed(_secretRepository.value) || _loading.value || !_canRetry.value) return
        val expectedGeneration = generation
        _loading.value = true
        _error.value = null
        overviewJob = viewModelScope.launch {
            try {
                val repo = repository.getRepo(repoPath, forceRefresh)
                if (expectedGeneration != generation) return@launch
                _repo.value = repo
                if (_commitRef.value == null) _commitRef.value = repo.default_branch
                _secretRepository.value = repo.isSecretRepository
                if (repo.isSecretRepository) clearPages() else loadSelectedPage()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (expectedGeneration != generation) return@launch
                AppDiagnostics.record("repository", "overview_load_failed=true", DiagnosticLevel.WARN, error = failure)
                if (failure is HttpException && failure.code() in setOf(401, 403, 404)) {
                    _repo.value = null
                    clearPages()
                }
                _error.value = repositoryLoadError(failure)
                repositoryRetryDelay(failure)?.let { waitMillis ->
                    _canRetry.value = false
                    cooldownJob = viewModelScope.launch {
                        delay(waitMillis)
                        if (expectedGeneration == generation) _canRetry.value = true
                    }
                }
            } finally {
                if (expectedGeneration == generation) _loading.value = false
            }
        }
    }

    private fun clearPages() {
        commitLoader.clear()
        branchLoader.clear()
        issueLoaders.values.forEach { it.clear() }
        pullLoaders.values.forEach { it.clear() }
        _releases.value = null
        _releasesError.value = null
    }
}

/** Secret 仓库的内容 API 不应从 App 中请求。 */
internal fun repoDetailRequestsAllowed(isSecretRepository: Boolean): Boolean = !isSecretRepository

class RepoDetailViewModelFactory(private val app: CNBApplication) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = RepoDetailViewModel(app) as T
}
