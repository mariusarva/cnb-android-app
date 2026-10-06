package top.maimaioo.cnbapp.android.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import top.maimaioo.cnbapp.android.data.model.Build

/** 每个仓库加载结束后发布一次快照，慢请求不会阻塞已取得的构建记录。 */
class RecentBuildsLoader(
    private val fetchBuilds: suspend (repoPath: String, limit: Int) -> List<Build>,
    private val limit: Int = 100,
    private val concurrency: Int = 4,
) {
    init {
        require(limit > 0)
        require(concurrency > 0)
    }

    fun load(repoPaths: List<String>, previousBuilds: List<Build>): Flow<RecentBuildsSnapshot> = channelFlow {
        val paths = repoPaths.filter(String::isNotBlank).distinct()
        val buildsByRepo = previousBuilds
            .filter { it.displayRepoPath in paths }
            .groupBy { it.displayRepoPath.orEmpty() }
            .toMutableMap()
        val requestSemaphore = Semaphore(concurrency)
        val snapshotMutex = Mutex()
        var completed = 0
        var failed = 0

        fun snapshot() = RecentBuildsSnapshot(
            builds = buildsByRepo.values.flatten()
                .distinctBy { it.displayRepoPath to it.sn }
                .sortedWith(compareByDescending<Build> { it.displayTime.orEmpty() }.thenByDescending { it.sn })
                .take(limit),
            completedRepos = completed,
            totalRepos = paths.size,
            failedRepos = failed,
        )

        send(snapshot())
        paths.map { repoPath ->
            async {
                val builds = try {
                    requestSemaphore.withPermit {
                        fetchBuilds(repoPath, limit).map { build ->
                            if (build.displayRepoPath.isNullOrBlank()) {
                                build.copy(repo_path = repoPath, repo_path_snake = null)
                            } else {
                                build
                            }
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
                snapshotMutex.withLock {
                    // 请求成功才替换旧记录；空结果表示该仓库确实没有构建。
                    if (builds != null) buildsByRepo[repoPath] = builds else failed++
                    completed++
                    send(snapshot())
                }
            }
        }.awaitAll()
    }
}

/** 构建列表及本轮仓库请求的进度；失败记录保留到用户重试。 */
data class RecentBuildsSnapshot(
    val builds: List<Build>,
    val completedRepos: Int,
    val totalRepos: Int,
    val failedRepos: Int,
)
