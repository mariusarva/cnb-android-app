package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.Group
import top.maimaioo.cnbapp.android.data.model.Repo

data class WorkbenchCatalog<T>(val items: List<T> = emptyList(), val loading: Boolean = false,
    val loaded: Boolean = false, val error: String? = null)

/** 组织和首页项目设置按需加载，不触发协作扫描或全部仓库构建扫描。 */
class WorkbenchCatalogViewModel(app: Application) : AndroidViewModel(app) {
    private val repository = (app as CNBApplication).apiRepository
    private val _repos = MutableStateFlow(WorkbenchCatalog<Repo>())
    val repos: StateFlow<WorkbenchCatalog<Repo>> = _repos
    private val _groups = MutableStateFlow(WorkbenchCatalog<Group>())
    val groups: StateFlow<WorkbenchCatalog<Group>> = _groups

    fun loadRepos(force: Boolean = false) {
        if (_repos.value.loading || (!force && _repos.value.loaded)) return
        viewModelScope.launch {
            _repos.value = _repos.value.copy(loading = true, error = null)
            try { _repos.value = WorkbenchCatalog(repository.getMyRepos(force), loaded = true) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { _repos.value = _repos.value.copy(loading = false, error = "仓库列表加载失败，请重试") }
        }
    }

    fun loadGroups(force: Boolean = false) {
        if (_groups.value.loading || (!force && _groups.value.loaded)) return
        viewModelScope.launch {
            _groups.value = _groups.value.copy(loading = true, error = null)
            try { _groups.value = WorkbenchCatalog(repository.getMyGroups(), loaded = true) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { _groups.value = _groups.value.copy(loading = false, error = "组织列表加载失败，请重试") }
        }
    }
}
