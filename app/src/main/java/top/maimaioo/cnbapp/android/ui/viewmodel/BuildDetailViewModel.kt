package top.maimaioo.cnbapp.android.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import top.maimaioo.cnbapp.android.data.model.Build
import top.maimaioo.cnbapp.android.data.model.BuildStageLog
import top.maimaioo.cnbapp.android.repository.CNBApiRepository

/** 构建详情数据，优先从状态接口取得比历史列表更完整的字段。 */
class BuildDetailViewModel(private val repository: CNBApiRepository) : ViewModel() {

    private val _build = MutableStateFlow<Build?>(null)
    val build: StateFlow<Build?> = _build

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private val _stageLogs = MutableStateFlow<Map<String, BuildStageLog>>(emptyMap())
    val stageLogs: StateFlow<Map<String, BuildStageLog>> = _stageLogs

    private val _stageLogLoading = MutableStateFlow<Set<String>>(emptySet())
    val stageLogLoading: StateFlow<Set<String>> = _stageLogLoading

    private val _stageLogErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val stageLogErrors: StateFlow<Map<String, String>> = _stageLogErrors

    private var currentKey: String? = null
    private var currentSn: String = ""
    private var loadGeneration = 0L
    private var detailJob: Job? = null
    private val stageJobs = mutableMapOf<String, Job>()

    fun load(repoPath: String, sn: String, forceRefresh: Boolean = false) {
        val key = "$repoPath\u0000$sn"
        if (!forceRefresh && currentKey == key && (_loading.value || _build.value != null)) return
        detailJob?.cancel()
        stageJobs.values.forEach(Job::cancel)
        stageJobs.clear()
        currentKey = key
        currentSn = sn
        val requestGeneration = ++loadGeneration
        _build.value = repository.getCachedBuild(repoPath, sn)
        _stageLogs.value = emptyMap()
        _stageLogLoading.value = emptySet()
        _stageLogErrors.value = emptyMap()
        _loading.value = true
        _error.value = null
        detailJob = viewModelScope.launch {
            try {
                val loaded = repository.getBuildDetails(repoPath, sn, forceRefresh).let { build ->
                    if (build.displayRepoPath.isNullOrBlank()) {
                        build.copy(repo_path = repoPath, repo_path_snake = null)
                    } else {
                        build
                    }
                }
                if (currentKey == key && loadGeneration == requestGeneration) _build.value = loaded
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AppDiagnostics.record("build", "operation_failed=true source=BuildDetailViewModel", DiagnosticLevel.WARN, error = error)
                if (currentKey == key && loadGeneration == requestGeneration) {
                    _error.value = error.message ?: "加载构建详情失败"
                }
            } finally {
                if (currentKey == key && loadGeneration == requestGeneration) _loading.value = false
            }
        }
    }

    fun loadStageLog(
        repoPath: String,
        pipelineId: String,
        stageId: String,
        status: String?,
    ) {
        val key = "$pipelineId/$stageId"
        if (key in _stageLogLoading.value) return
        val buildKey = currentKey ?: return
        val sn = currentSn
        val requestGeneration = loadGeneration
        _stageLogLoading.update { it + key }
        _stageLogErrors.update { it - key }
        stageJobs[key] = viewModelScope.launch {
            try {
                // 每次展开交给 Repository 判断是否复用，运行中阶段不会永久停留在旧日志。
                val log = repository.getBuildStageLog(repoPath, sn, pipelineId, stageId, status)
                if (currentKey == buildKey && loadGeneration == requestGeneration) {
                    _stageLogs.update { it + (key to log) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AppDiagnostics.record("build", "operation_failed=true source=BuildDetailViewModel", DiagnosticLevel.WARN, error = error)
                if (currentKey == buildKey && loadGeneration == requestGeneration) {
                    _stageLogErrors.update { it + (key to stageLogErrorMessage(error)) }
                }
            } finally {
                if (currentKey == buildKey && loadGeneration == requestGeneration) {
                    _stageLogLoading.update { it - key }
                }
            }
        }
    }
}

class BuildDetailViewModelFactory(
    private val app: CNBApplication,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        BuildDetailViewModel(app.apiRepository) as T
}

/** 保留明确的 HTTP 状态，帮助区分日志未就绪、权限及网络错误。 */
internal fun stageLogErrorMessage(error: Exception): String = when (error) {
    is retrofit2.HttpException -> when (error.code()) {
        404 -> "该阶段日志暂不可用（HTTP 404），请刷新构建后重试。"
        403 -> "没有读取该阶段日志的权限（HTTP 403）。"
        else -> "加载阶段日志失败（HTTP ${error.code()}），请重试。"
    }
    is java.io.IOException -> "无法连接日志接口，请检查网络后重试。"
    else -> "加载构建日志失败，请重试。"
}
