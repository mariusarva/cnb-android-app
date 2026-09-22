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
import top.maimaioo.cnbapp.android.data.model.Build
import top.maimaioo.cnbapp.android.repository.CNBApiRepository

/** 构建详情数据，优先从状态接口取得比历史列表更完整的字段。 */
class BuildDetailViewModel(app: Application) : AndroidViewModel(app) {

    private val repository: CNBApiRepository = (app as CNBApplication).apiRepository

    private val _build = MutableStateFlow<Build?>(null)
    val build: StateFlow<Build?> = _build

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private var currentKey: String? = null

    fun load(repoPath: String, sn: String) {
        val key = "$repoPath\u0000$sn"
        if (currentKey == key && (_loading.value || _build.value != null)) return
        currentKey = key
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            try {
                _build.value = repository.getBuildDetails(repoPath, sn).let { build ->
                    if (build.displayRepoPath.isNullOrBlank()) {
                        build.copy(repo_path = repoPath, repo_path_snake = null)
                    } else {
                        build
                    }
                }
            } catch (error: Exception) {
                _error.value = error.message ?: "加载构建详情失败"
            } finally {
                _loading.value = false
            }
        }
    }
}

class BuildDetailViewModelFactory(
    private val app: CNBApplication,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        BuildDetailViewModel(app) as T
}
