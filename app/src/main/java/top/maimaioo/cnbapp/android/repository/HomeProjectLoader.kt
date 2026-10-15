package top.maimaioo.cnbapp.android.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import top.maimaioo.cnbapp.android.data.model.Build
import top.maimaioo.cnbapp.android.data.model.PullRequest
import top.maimaioo.cnbapp.android.data.model.Repo

data class HomeSummary<T>(val value: T? = null, val loading: Boolean = false, val error: String? = null)

data class HomeProjectState(
    val repo: Repo,
    val loading: Boolean = true,
    val error: String? = null,
    val build: HomeSummary<Build> = HomeSummary(),
    val pulls: HomeSummary<List<PullRequest>> = HomeSummary(),
)

/** 只加载钉住项目，构建和 PR 独立发布；PR 继续走账号共享的缓存及限流队列。 */
class HomeProjectLoader(private val repository: CNBApiRepository) {
    fun load(pinned: Repo, force: Boolean = false): Flow<HomeProjectState> = channelFlow {
        // 已知 Secret 只显示网页访问边界，不探测原生详情、PR 或构建接口。
        if (pinned.isSecretRepository) {
            send(HomeProjectState(pinned, loading = false))
            return@channelFlow
        }
        val repo = try {
            repository.getRepo(pinned.path, forceRefresh = force)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            send(HomeProjectState(pinned, loading = false, error = "仓库暂不可用，点击重试"))
            return@channelFlow
        }
        if (repo.isSecretRepository) {
            send(HomeProjectState(repo.copy(path = pinned.path), loading = false))
            return@channelFlow
        }
        var current = HomeProjectState(repo.copy(path = pinned.path), loading = false,
            build = HomeSummary(loading = true), pulls = HomeSummary(loading = true))
        send(current)
        val mutex = Mutex()
        suspend fun publish(update: (HomeProjectState) -> HomeProjectState) = mutex.withLock {
            current = update(current)
            send(current)
        }
        launch {
            val build = try {
                HomeSummary(value = repository.getRecentBuilds(pinned.path, limit = 1).firstOrNull())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                HomeSummary<Build>(error = "构建暂不可用，点击重试")
            }
            publish { it.copy(build = build) }
        }
        launch {
            val pulls = try {
                HomeSummary(value = repository.getPulls(pinned.path, state = "open", pageSize = HOME_PULL_PAGE_SIZE, forceRefresh = force))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                HomeSummary<List<PullRequest>>(error = "PR 暂不可用，点击重试")
            }
            publish { it.copy(pulls = pulls) }
        }
    }
}

const val HOME_PULL_PAGE_SIZE = 20

/** 满页只提供数量下限，避免把首页读取的一页误报为完整开放总数。 */
fun homePullLabel(pulls: List<PullRequest>): String = when {
    pulls.isEmpty() -> "暂无开放 PR"
    pulls.size >= HOME_PULL_PAGE_SIZE -> "$HOME_PULL_PAGE_SIZE+ 个开放 PR"
    else -> "${pulls.size} 个开放 PR"
}
