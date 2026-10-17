package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import top.maimaioo.cnbapp.android.repository.HomeSyncCoordinator
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.local.HomeLayout
import top.maimaioo.cnbapp.android.data.local.HomePreferences
import top.maimaioo.cnbapp.android.data.model.Repo
import top.maimaioo.cnbapp.android.data.model.User
import top.maimaioo.cnbapp.android.repository.HomeProjectLoader
import top.maimaioo.cnbapp.android.repository.HomeProjectState
import top.maimaioo.cnbapp.android.repository.isActiveBuildStatus

/** 与账号导航同生命周期，切换布局与顺序只更新本地状态，不重复请求摘要。 */
class WorkbenchViewModel(app: Application) : AndroidViewModel(app) {
    private val application = app as CNBApplication
    private val preferences = application.homePreferences
    private val repository = application.apiRepository
    private val loader = HomeProjectLoader(repository)
    val settings = preferences.state
    private val _layout = MutableStateFlow(preferences.state.value.layout)
    val layout: StateFlow<HomeLayout> = _layout
    private val sync = HomeSyncCoordinator(preferences, application.homeSyncClient, application.oauthManager,
        CoroutineScope(viewModelScope.coroutineContext + Dispatchers.IO))
    val syncStatus = sync.status
    private val _pinned = MutableStateFlow<List<Repo>>(emptyList())
    val pinned: StateFlow<List<Repo>> = _pinned
    private val _projects = MutableStateFlow<Map<String, HomeProjectState>>(emptyMap())
    val projects: StateFlow<Map<String, HomeProjectState>> = _projects
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error
    private val _notices = MutableSharedFlow<PinNotice>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val notices = _notices.asSharedFlow()
    private val writes = Mutex()
    private val _accountReady = MutableStateFlow(false)
    val accountReady: StateFlow<Boolean> = _accountReady
    private var account: String? = null
    private var generation = -1L
    private var active = false
    private val jobs = mutableMapOf<String, Job>()
    private val loadedAt = mutableMapOf<String, Long>()
    private val concurrency = Semaphore(3)
    private var activeStatusJob: Job? = null

    init {
        viewModelScope.launch { settings.collect { syncPinned() } }
        viewModelScope.launch { sync.notices.collect { _error.value = it } }
        viewModelScope.launch {
            application.oauthManager.accountGeneration.collect { value ->
                if (generation != value) bindAccount(null, value)
            }
        }
    }

    fun bindAccount(user: User?, accountGeneration: Long = application.oauthManager.accountGeneration.value) {
        val key = HomePreferences.accountKey(user)
        if (account == key && generation == accountGeneration) return
        jobs.values.forEach(Job::cancel)
        jobs.clear()
        activeStatusJob?.cancel()
        loadedAt.clear()
        _projects.value = emptyMap()
        account = key
        generation = accountGeneration
        _accountReady.value = key != null
        sync.bind(key, accountGeneration)
        syncPinned()
    }

    private fun syncPinned() {
        val pinned = settings.value.accounts[account].orEmpty()
        _pinned.value = pinned
        _layout.value = preferences.layoutFor(account)
        val paths = pinned.mapTo(hashSetOf(), Repo::path)
        jobs.keys.filterNot(paths::contains).forEach { jobs.remove(it)?.cancel(); loadedAt.remove(it) }
        _projects.update { it.filterKeys(paths::contains) }
        if (active) pinned.filterNot { it.path in _projects.value }.forEach { load(it, false) }
    }

    fun setActive(value: Boolean) {
        if (active == value) return
        active = value
        if (value) refresh(false) else activeStatusJob?.cancel()
    }

    fun refresh(force: Boolean = true) {
        _pinned.value.forEach { repo ->
            if (force || System.currentTimeMillis() - (loadedAt[repo.path] ?: 0L) > 60_000L) load(repo, force)
        }
    }

    fun retry(repo: Repo) = load(repo, true)

    private fun load(repo: Repo, force: Boolean) {
        if (jobs[repo.path]?.isActive == true) return
        val expectedAccount = account ?: return
        _projects.update { it + (repo.path to HomeProjectState(repo)) }
        jobs[repo.path] = viewModelScope.launch {
            concurrency.withPermit {
                loader.load(repo, force).collect { state ->
                    if (account == expectedAccount && _pinned.value.any { it.path == repo.path }) {
                        _projects.update { it + (repo.path to state) }
                    }
                }
                loadedAt[repo.path] = System.currentTimeMillis()
            }
        }
    }

    /** 仅首页可见时刷新仍在运行的构建，离开首页即停止轮询。 */
    fun refreshActiveBuilds() {
        if (!active || activeStatusJob?.isActive == true) return
        val expectedAccount = account ?: return
        activeStatusJob = viewModelScope.launch {
            _projects.value.forEach { (path, state) ->
                val build = state.build.value ?: return@forEach
                if (!isActiveBuildStatus(build.status)) return@forEach
                try {
                    val updated = repository.refreshBuildStatus(build)
                    if (active && account == expectedAccount) _projects.update { current ->
                        val latest = current[path] ?: return@update current
                        if (latest.build.value?.sn != build.sn) current
                        else current + (path to latest.copy(build = latest.build.copy(value = updated, error = null)))
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    if (active && account == expectedAccount) _projects.update { current ->
                        val latest = current[path] ?: return@update current
                        current + (path to latest.copy(build = latest.build.copy(error = "构建状态刷新失败，点击重试")))
                    }
                }
            }
        }
    }

    fun setLayout(layout: HomeLayout) {
        val key = account ?: return
        persist(key, { preferences.setLayout(key, layout) })
    }

    fun setSyncForeground(value: Boolean) = sync.foreground(value)
    fun setSyncOnline(value: Boolean) = sync.connectivity(value)
    fun setSorting(value: Boolean) = sync.editing(value)
    fun retrySync() = sync.retry()

    fun setPinned(repo: Repo, pinned: Boolean) {
        val key = account ?: return
        val expectedGeneration = generation
        val position = preferences.state.value.accounts[key].orEmpty().indexOfFirst { it.path == repo.path }
        persist(key, { preferences.setPinned(key, repo, pinned) }) {
            _notices.emit(PinNotice(repo, pinned, position, key, expectedGeneration))
        }
    }

    fun undoPin(notice: PinNotice) {
        val key = account ?: return
        if (key != notice.account || generation != notice.generation) return
        persist(key, { preferences.setPinned(key, notice.repo, !notice.pinned, notice.position.takeIf { it >= 0 }) })
    }

    fun reorder(paths: List<String>) {
        val key = account ?: return
        persist(key, { preferences.reorder(key, paths) })
    }

    private fun persist(key: String, write: () -> Unit, onSaved: suspend () -> Unit = {}) {
        val expectedGeneration = generation
        viewModelScope.launch {
            try {
                writes.withLock { withContext(Dispatchers.IO) {
                    if (account == key && generation == expectedGeneration && application.oauthManager.accountGeneration.value == expectedGeneration) write()
                } }
                if (account == key && generation == expectedGeneration) onSaved()
            }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { _error.value = "首页设置保存失败，请重试" }
        }
    }

    override fun onCleared() { sync.close(); super.onCleared() }

    fun clearError() { _error.value = null }
}

data class PinNotice(val repo: Repo, val pinned: Boolean, val position: Int, val account: String, val generation: Long)
