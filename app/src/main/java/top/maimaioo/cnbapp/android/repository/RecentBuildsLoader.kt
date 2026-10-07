package top.maimaioo.cnbapp.android.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.net.SocketTimeoutException
import retrofit2.HttpException
import top.maimaioo.cnbapp.android.data.model.Build

/** 每个仓库加载结束后发布一次快照，慢请求不会阻塞已取得的构建记录。 */
class RecentBuildsLoader(
    private val fetchBuilds: suspend (repoPath: String, limit: Int) -> List<Build>,
    private val limit: Int = 100,
    private val concurrency: Int = 4,
    private val maxTransientRetries: Int = 1,
    private val transientRetryDelayMillis: Long = 750L,
) {
    init {
        require(limit > 0)
        require(concurrency > 0)
        require(maxTransientRetries >= 0)
        require(transientRetryDelayMillis >= 0)
    }

    /** 可仅重试失败仓库；其余可见仓库的已有记录仍保留在快照中。 */
    fun load(
        repoPaths: List<String>,
        previousBuilds: List<Build>,
        refreshRepoPaths: List<String> = repoPaths,
    ): Flow<RecentBuildsSnapshot> = channelFlow {
        val paths = repoPaths.filter(String::isNotBlank).toSet()
        val requestedPaths = refreshRepoPaths.filter { it in paths }.distinct()
        val buildsByRepo = previousBuilds
            .filter { it.displayRepoPath in paths }
            .groupBy { it.displayRepoPath.orEmpty() }
            .toMutableMap()
        val requestSemaphore = Semaphore(concurrency)
        val snapshotMutex = Mutex()
        var completed = 0
        val failures = linkedMapOf<String, BuildLoadFailure>()

        fun snapshot() = RecentBuildsSnapshot(
            builds = buildsByRepo.values.flatten()
                .distinctBy { it.displayRepoPath to it.sn }
                .sortedWith(compareByDescending<Build> { it.displayTime.orEmpty() }.thenByDescending { it.sn })
                .take(limit),
            completedRepos = completed,
            totalRepos = requestedPaths.size,
            failedRepositories = failures.values.sortedBy { it.repoPath },
        )

        send(snapshot())
        requestedPaths.map { repoPath ->
            async {
                var failure: BuildLoadFailure? = null
                var retries = 0
                var finished = false
                var builds: List<Build>? = null
                while (!finished) {
                    try {
                        builds = requestSemaphore.withPermit {
                            fetchBuilds(repoPath, limit).map { build ->
                                if (build.displayRepoPath.isNullOrBlank()) {
                                    build.copy(repo_path = repoPath, repo_path_snake = null)
                                } else {
                                    build
                                }
                            }
                        }
                        finished = true
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        val kind = error.toBuildLoadFailureKind()
                        if (kind.isTransientNetworkFailure() && retries < maxTransientRetries) {
                            retries++
                            delay(transientRetryDelayMillis)
                        } else {
                            failure = BuildLoadFailure(
                                repoPath = repoPath,
                                kind = kind,
                                statusCode = (error as? HttpException)?.code(),
                            )
                            finished = true
                        }
                    }
                }
                snapshotMutex.withLock {
                    // 请求成功才替换旧记录；空结果表示该仓库确实没有构建。
                    if (builds != null) {
                        buildsByRepo[repoPath] = builds
                    } else {
                        failure?.let { failures[repoPath] = it }
                    }
                    completed++
                    send(snapshot())
                }
            }
        }.awaitAll()
    }
}

private fun BuildLoadFailureKind.isTransientNetworkFailure(): Boolean =
    this == BuildLoadFailureKind.NETWORK || this == BuildLoadFailureKind.TIMEOUT

/** 构建列表及本轮请求进度；失败详情不包含原始异常、响应正文或凭据。 */
data class RecentBuildsSnapshot(
    val builds: List<Build>,
    val completedRepos: Int,
    val totalRepos: Int,
    val failedRepositories: List<BuildLoadFailure> = emptyList(),
) {
    val failedRepos: Int get() = failedRepositories.size
}

enum class BuildLoadFailureKind {
    HTTP,
    NETWORK,
    TIMEOUT,
    RESPONSE,
    UNKNOWN,
}

data class BuildLoadFailure(
    val repoPath: String,
    val kind: BuildLoadFailureKind,
    val statusCode: Int? = null,
)

internal fun Exception.toBuildLoadFailureKind(): BuildLoadFailureKind = when (this) {
    is HttpException -> BuildLoadFailureKind.HTTP
    is SocketTimeoutException -> BuildLoadFailureKind.TIMEOUT
    is IOException -> BuildLoadFailureKind.NETWORK
    is SerializationException -> BuildLoadFailureKind.RESPONSE
    else -> BuildLoadFailureKind.UNKNOWN
}
