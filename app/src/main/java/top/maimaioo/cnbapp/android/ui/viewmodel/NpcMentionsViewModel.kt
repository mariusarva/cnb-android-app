package top.maimaioo.cnbapp.android.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.maimaioo.cnbapp.android.repository.NpcCatalogRepository

/** Issue 和 PR 使用同一目录缓存，输入 @ 时才请求，离开页面取消等待。 */
class NpcMentionsViewModel(private val catalog: NpcCatalogRepository) : ViewModel() {
    val state = catalog.state
    private var loadJob: Job? = null

    fun load(force: Boolean = false) {
        if (loadJob?.isActive == true) return
        loadJob = viewModelScope.launch { catalog.load(force) }
    }
}

class NpcMentionsViewModelFactory(private val catalog: NpcCatalogRepository) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = NpcMentionsViewModel(catalog) as T
}
