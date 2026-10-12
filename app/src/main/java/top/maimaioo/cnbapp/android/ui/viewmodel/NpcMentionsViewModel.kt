package top.maimaioo.cnbapp.android.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import top.maimaioo.cnbapp.android.repository.NpcCatalogRepository
import top.maimaioo.cnbapp.android.ui.components.npcRoleAvatarUrls

/** Issue 和 PR 共享 NPC 目录，并在详情页后台预热角色头像。 */
class NpcMentionsViewModel(
    private val catalog: NpcCatalogRepository,
    private val preloadAvatars: (List<String>) -> Unit,
) : ViewModel() {
    val state = catalog.state
    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            state.map { catalogState -> npcRoleAvatarUrls(catalogState.entries) }
                .distinctUntilChanged()
                .collect { urls ->
                    if (urls.isNotEmpty()) preloadAvatars(urls)
                }
        }
        load()
    }

    fun load(force: Boolean = false) {
        if (loadJob?.isActive == true) return
        loadJob = viewModelScope.launch { catalog.load(force) }
    }
}

class NpcMentionsViewModelFactory(
    private val catalog: NpcCatalogRepository,
    private val preloadAvatars: (List<String>) -> Unit,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        NpcMentionsViewModel(catalog, preloadAvatars) as T
}
