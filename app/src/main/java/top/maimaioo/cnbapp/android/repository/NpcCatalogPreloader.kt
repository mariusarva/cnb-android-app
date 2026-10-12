package top.maimaioo.cnbapp.android.repository

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import top.maimaioo.cnbapp.android.data.model.NpcCatalogState
import top.maimaioo.cnbapp.android.data.model.NpcRepositoryEntry

/** 登录后立即预热目录及其头像，任务属于应用会话，不依赖评论框或详情页的存活。 */
internal class NpcCatalogPreloader(
    private val applicationScope: CoroutineScope,
    private val state: StateFlow<NpcCatalogState>,
    private val loadCatalog: suspend (Boolean) -> Unit,
    private val preloadEntries: (List<NpcRepositoryEntry>) -> Unit,
) {
    private var sessionScope: CoroutineScope? = null
    private var loadJob: Job? = null

    @Synchronized
    fun start() {
        if (sessionScope != null) return
        val scope = CoroutineScope(
            applicationScope.coroutineContext + SupervisorJob(applicationScope.coroutineContext[Job]),
        )
        sessionScope = scope
        scope.launch {
            state.map { it.entries }.distinctUntilChanged().collect { entries -> preloadEntries(entries) }
        }
        refresh()
    }

    /** 详情页只请求应用会话刷新，离开页面不会取消后台预热。 */
    @Synchronized
    fun refresh(force: Boolean = false) {
        val scope = sessionScope ?: return
        if (loadJob?.isActive == true) return
        loadJob = scope.launch { loadCatalog(force) }
    }

    @Synchronized
    fun stop() {
        sessionScope?.cancel()
        sessionScope = null
        loadJob = null
    }
}
