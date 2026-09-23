package top.maimaioo.cnbapp.android.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.Repo
import top.maimaioo.cnbapp.android.repository.CNBApiRepository

/** 组织仓库页数据。接口返回当前身份有权限看到的仓库，不在客户端过滤公开性。 */
class GroupReposViewModel(app: Application) : AndroidViewModel(app) {

    private val repository: CNBApiRepository = (app as CNBApplication).apiRepository

    private val _repos = MutableStateFlow<List<Repo>>(emptyList())
    val repos: StateFlow<List<Repo>> = _repos

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private var currentGroupPath: String? = null

    fun load(groupPath: String) {
        if (currentGroupPath == groupPath && (_loading.value || _repos.value.isNotEmpty())) return
        currentGroupPath = groupPath
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            try {
                _repos.value = repository.getGroupRepos(groupPath)
            } catch (error: Exception) {
                _error.value = error.message ?: "加载组织仓库失败"
            } finally {
                _loading.value = false
            }
        }
    }

    fun clearError() {
        _error.value = null
    }
}

class GroupReposViewModelFactory(
    private val app: CNBApplication,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        GroupReposViewModel(app) as T
}
