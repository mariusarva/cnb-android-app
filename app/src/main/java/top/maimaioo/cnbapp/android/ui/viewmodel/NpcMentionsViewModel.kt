package top.maimaioo.cnbapp.android.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import top.maimaioo.cnbapp.android.repository.NpcCatalogRepository

/** Issue 和 PR 共享应用会话已预热的 NPC 目录。 */
class NpcMentionsViewModel(
    private val catalog: NpcCatalogRepository,
    private val refreshCatalog: (Boolean) -> Unit,
) : ViewModel() {
    val state = catalog.state

    fun load(force: Boolean = false) {
        refreshCatalog(force)
    }
}

class NpcMentionsViewModelFactory(
    private val catalog: NpcCatalogRepository,
    private val refreshCatalog: (Boolean) -> Unit,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        NpcMentionsViewModel(catalog, refreshCatalog) as T
}
