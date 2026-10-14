package top.maimaioo.cnbapp.android.ui.viewmodel

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import retrofit2.HttpException
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import top.maimaioo.cnbapp.android.repository.PullRequestRepositoryUnavailableException
import top.maimaioo.cnbapp.android.utils.parseRetryAfterMillis

data class RepositoryPageState<T>(
    val items: List<T> = emptyList(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val hasMore: Boolean = false,
    val error: String? = null,
    val canRetry: Boolean = true,
)

/** 仓库各标签共用的按需分页：失败保留内容、重试原页、去重及阻止迟到响应。 */
internal class RepositoryPageLoader<T>(
    private val scope: CoroutineScope,
    private val identity: (T) -> String,
    private val fetch: suspend (page: Int, forceRefresh: Boolean) -> List<T>,
    private val pageSize: Int = 20,
) {
    private val mutableState = MutableStateFlow(RepositoryPageState<T>())
    val state: StateFlow<RepositoryPageState<T>> = mutableState
    private var nextPage = 1
    private var failedPage = 1
    private var failedForce = false
    private var forceFollowingPages = false
    private var generation = 0L
    private var job: Job? = null
    private var cooldownJob: Job? = null

    fun loadInitial() {
        if (!state.value.loaded && state.value.error == null) request(1, false)
    }

    fun refresh() = request(1, true)

    fun loadMore() {
        if (state.value.loaded && state.value.hasMore) request(nextPage, forceFollowingPages)
    }

    fun retry() = request(failedPage, failedForce)

    fun clear() {
        generation++
        job?.cancel()
        cooldownJob?.cancel()
        nextPage = 1
        forceFollowingPages = false
        mutableState.value = RepositoryPageState()
    }

    private fun request(page: Int, forceRefresh: Boolean) {
        if (state.value.loading || !state.value.canRetry) return
        val expectedGeneration = generation
        mutableState.value = state.value.copy(loading = true, error = null)
        job = scope.launch {
            try {
                val response = fetch(page, forceRefresh)
                if (expectedGeneration != generation) return@launch
                val oldItems = if (page == 1) emptyList() else state.value.items
                val items = (oldItems + response).distinctBy(identity)
                // 重复整页也必须终止，否则服务端忽略 page 时会无限加载。
                val added = items.size - oldItems.size
                nextPage = page + 1
                if (page == 1) forceFollowingPages = forceRefresh
                mutableState.value = RepositoryPageState(
                    items = items,
                    loaded = true,
                    hasMore = response.size >= pageSize && added > 0,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (expectedGeneration != generation) return@launch
                AppDiagnostics.record("repository", "page_load_failed=true page=$page", DiagnosticLevel.WARN, error = failure)
                val forbidden = failure is HttpException && failure.code() in setOf(401, 403, 404)
                failedPage = if (forbidden) 1 else page
                failedForce = forceRefresh || forbidden
                if (forbidden) nextPage = 1
                val waitMillis = repositoryRetryDelay(failure)
                mutableState.value = state.value.copy(
                    items = if (forbidden) emptyList() else state.value.items,
                    loaded = !forbidden && state.value.loaded,
                    hasMore = !forbidden && state.value.hasMore,
                    error = repositoryLoadError(failure),
                    canRetry = waitMillis == null,
                )
                if (waitMillis != null) {
                    cooldownJob?.cancel()
                    cooldownJob = scope.launch {
                        delay(waitMillis)
                        if (expectedGeneration == generation) mutableState.value = state.value.copy(canRetry = true)
                    }
                }
            } finally {
                if (expectedGeneration == generation) mutableState.value = state.value.copy(loading = false)
            }
        }
    }
}

/** 只向界面提供操作提示，避免展示服务端正文或原始异常中的私有信息。 */
internal fun repositoryLoadError(failure: Throwable): String = when {
    failure is HttpException && failure.code() == 429 -> "请求过于频繁，请等待限流冷却结束后重试"
    failure is HttpException && failure.code() in setOf(401, 403) -> "无法读取，请检查登录授权与仓库访问权限"
    (failure is HttpException && failure.code() == 404) || failure is PullRequestRepositoryUnavailableException ->
        "仓库或内容不存在，或当前账号没有访问权限"
    failure is HttpException && failure.code() == 409 -> "仓库暂无可读取的提交，请稍后重试"
    else -> "加载失败，请检查网络后重试"
}

internal fun repositoryRetryDelay(failure: Throwable): Long? =
    if (failure is HttpException && failure.code() == 429) {
        parseRetryAfterMillis(failure.response()?.headers()?.get("Retry-After"))?.coerceAtLeast(1_000) ?: 30_000
    } else null
