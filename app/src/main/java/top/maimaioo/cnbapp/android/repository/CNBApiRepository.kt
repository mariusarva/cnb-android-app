package top.maimaioo.cnbapp.android.repository

import top.maimaioo.cnbapp.android.data.model.*
import top.maimaioo.cnbapp.android.network.CNBApiService
import top.maimaioo.cnbapp.android.network.ChangedFile
import top.maimaioo.cnbapp.android.network.CreateCommentRequest
import top.maimaioo.cnbapp.android.network.CreateIssueRequest
import top.maimaioo.cnbapp.android.network.StartBuildRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics

/**
 * CNB 数据仓库：对 API 服务做轻量封装，统一 IO 线程调度。
 */
class CNBApiRepository(private val api: CNBApiService) {

    private val currentUserRequest = CachedRequest<User>(ACCOUNT_CACHE_TTL_NANOS)
    private val reposRequest = CachedRequest<List<Repo>>(ACCOUNT_CACHE_TTL_NANOS)
    private val buildSummariesCache = BoundedExpiringCache<BuildCacheKey, Build>(MAX_CACHED_BUILD_SUMMARIES)
    private val buildDetailsCache = BoundedExpiringCache<BuildCacheKey, Build>(MAX_CACHED_BUILD_DETAILS)
    private val stageLogsCache = BoundedExpiringCache<StageLogCacheKey, BuildStageLog>(MAX_CACHED_STAGE_LOGS)

    suspend fun getCurrentUser(): User = withContext(Dispatchers.IO) {
        currentUserRequest.get { api.getCurrentUser() }
    }

    suspend fun getMyGroups(): List<Group> = withContext(Dispatchers.IO) { api.getMyGroups() }

    suspend fun getMyRepos(): List<Repo> = withContext(Dispatchers.IO) {
        reposRequest.get {
            coroutineScope {
                // 两套仓库列表并行读取，账户请求与个人资料页共用，避免启动时重复加载。
                val visible = async {
                    loadAllPages { page, _ ->
                        api.getMyRepos(page = page, pageSize = REPO_PAGE_SIZE, role = REPO_MINIMUM_ROLE)
                    }
                }
                val currentUserResult = async { requestResult { getCurrentUser() } }
                val currentUser = currentUserResult.await().getOrNull()
                val profileRepos = requestResult {
                    val username = currentUser?.username?.takeIf(String::isNotBlank)
                        ?: return@requestResult emptyList<Repo>()
                    loadAllPages { page, _ ->
                        api.getUserRepos(username, page = page, pageSize = REPO_PAGE_SIZE, role = REPO_MINIMUM_ROLE)
                    }
                }.getOrElse { emptyList() }
                val visibleRepos = visible.await()
                val mergedRepos = mergeRepos(visibleRepos, profileRepos)
                AppDiagnostics.record(
                    "repos",
                    "仓库列表 visible=${visibleRepos.size} profile=${profileRepos.size} merged=${mergedRepos.size} " +
                        "server_count=${currentUser?.repoCount ?: 0}",
                )
                mergedRepos
            }
        }
    }

    suspend fun getMyIssues(state: String? = null): List<Issue> =
        withContext(Dispatchers.IO) { api.getMyIssues(state = state) }

    suspend fun getMyStaredRepos(): List<Repo> = withContext(Dispatchers.IO) {
        loadAllPages { page, pageSize -> api.getMyStaredRepos(page = page, pageSize = pageSize) }
    }

    suspend fun getGroupRepos(slug: String): List<Repo> = withContext(Dispatchers.IO) {
        loadAllPages { page, pageSize -> api.getGroupRepos(slug, page = page, pageSize = pageSize) }
    }

    suspend fun getSubGroups(slug: String): List<Group> =
        withContext(Dispatchers.IO) { api.getSubGroups(slug) }

    suspend fun getRepo(repoPath: String): Repo =
        withContext(Dispatchers.IO) { api.getRepo(repoPath) }

    suspend fun getBranches(repoPath: String): List<Branch> =
        withContext(Dispatchers.IO) { api.getBranches(repoPath) }

    suspend fun getTags(repoPath: String): List<Tag> =
        withContext(Dispatchers.IO) { api.getTags(repoPath) }

    suspend fun getCommits(repoPath: String, ref: String? = null): List<Commit> =
        withContext(Dispatchers.IO) { api.getCommits(repoPath, sha = ref) }

    suspend fun getContents(repoPath: String, ref: String? = null, path: String? = null): List<ContentItem> =
        withContext(Dispatchers.IO) {
            val response = if (path.isNullOrBlank()) {
                api.getContents(repoPath, ref = ref)
            } else {
                api.getContentsAtPath(repoPath, path, ref = ref)
            }
            if (response.entries.isNotEmpty()) {
                response.entries
            } else if (response.name.isNotBlank()) {
                listOf(
                    ContentItem(
                        name = response.name,
                        path = response.path,
                        type = response.type,
                        size = response.size,
                        content = response.content,
                    )
                )
            } else {
                emptyList()
            }
        }

    suspend fun getRawFile(repoPath: String, refWithPath: String): String =
        withContext(Dispatchers.IO) { api.getRawFile(repoPath, refWithPath).use { it.string() } }

    suspend fun getFileContent(repoPath: String, ref: String?, path: String): String =
        withContext(Dispatchers.IO) {
            val response = api.getContentsAtPath(repoPath, path, ref = ref)
            val content = response.content ?: error("文件内容为空")
            if (response.encoding.equals("base64", ignoreCase = true)) {
                decodeBase64Utf8(content)
            } else {
                content
            }
        }

    suspend fun getIssues(repoPath: String, state: String? = null): List<Issue> =
        withContext(Dispatchers.IO) { api.getIssues(repoPath, state = state) }

    suspend fun getIssue(repoPath: String, number: Int): Issue =
        withContext(Dispatchers.IO) { api.getIssue(repoPath, number) }

    suspend fun createIssue(repoPath: String, title: String, description: String?): Issue =
        withContext(Dispatchers.IO) {
            api.createIssue(repoPath, CreateIssueRequest(title = title, description = description))
        }

    suspend fun getIssueComments(repoPath: String, number: Int): List<Note> =
        withContext(Dispatchers.IO) { api.getIssueComments(repoPath, number) }

    suspend fun createIssueComment(repoPath: String, number: Int, body: String): Note =
        withContext(Dispatchers.IO) {
            api.createIssueComment(repoPath, number, CreateCommentRequest(body))
        }

    suspend fun getLabels(repoPath: String): List<Label> =
        withContext(Dispatchers.IO) { api.getLabels(repoPath) }

    suspend fun getPulls(repoPath: String, state: String? = null): List<PullRequest> =
        withContext(Dispatchers.IO) { api.getPulls(repoPath, state = state) }

    suspend fun getPull(repoPath: String, number: Int): PullRequest =
        withContext(Dispatchers.IO) { api.getPull(repoPath, number) }

    suspend fun getPullFiles(repoPath: String, number: Int): List<ChangedFile> =
        withContext(Dispatchers.IO) { api.getPullFiles(repoPath, number) }

    suspend fun getPullCommits(repoPath: String, number: Int): List<Commit> =
        withContext(Dispatchers.IO) { api.getPullCommits(repoPath, number) }

    suspend fun getRecentBuilds(repoPath: String, limit: Int): List<Build> = withContext(Dispatchers.IO) {
        require(limit in 1..100) { "构建记录数量必须在 1 到 100 之间" }
        val generation = buildSummariesCache.generation()
        api.getBuildLogs(repoPath, page = 1, pageSize = limit).data.map { build ->
            val summary = build.withRepoPath(repoPath)
            if (summary.sn.isNotBlank()) {
                buildSummariesCache.put(
                    BuildCacheKey(repoPath, summary.sn), summary, buildCacheTtl(summary.status), generation,
                )
            }
            summary
        }
    }

    /** 先显示列表中已有的构建信息，详情请求只补充阶段状态。 */
    fun getCachedBuild(repoPath: String, sn: String): Build? {
        val key = BuildCacheKey(repoPath, sn)
        return buildDetailsCache.get(key) ?: buildSummariesCache.get(key)
    }

    suspend fun getBuildDetails(repoPath: String, sn: String, forceRefresh: Boolean = false): Build = withContext(Dispatchers.IO) {
        val cacheKey = BuildCacheKey(repoPath, sn)
        val generation = buildDetailsCache.generation()
        if (!forceRefresh) buildDetailsCache.get(cacheKey)?.let { return@withContext it }
        val summary = if (forceRefresh) null else buildSummariesCache.get(cacheKey)

        // 从列表进入时无需再查历史；通过链接直接进入时，历史和状态仍并发请求。
        val (historyResult, statusResult) = coroutineScope {
            val history = async {
                requestResult { summary ?: api.getBuildLogs(repoPath, sn = sn, page = 1, pageSize = 1).data.firstOrNull() }
            }
            val status = async { requestResult { api.getBuildStatus(repoPath, sn) } }
            history.await() to status.await()
        }
        val history = historyResult.getOrNull()
        val status = statusResult.getOrNull()
        if (history == null && status == null) {
            throw historyResult.exceptionOrNull()
                ?: statusResult.exceptionOrNull()
                ?: IllegalStateException("构建详情为空")
        }

        val base = history ?: Build(sn = sn, repo_path = repoPath)
        val build = base.copy(
            status = status?.status?.takeIf(String::isNotBlank) ?: base.status,
            pipeline_statuses = status?.pipelines_status ?: base.pipeline_statuses,
        ).withRepoPath(repoPath)
        // 部分接口失败时不缓存详情，避免把缺失阶段的终态结果长期复用。
        if (history != null && status != null) {
            buildDetailsCache.put(cacheKey, build, buildCacheTtl(build.status), generation)
        }
        build
    }

    suspend fun getBuildStatus(repoPath: String, sn: String): BuildStatusResponse =
        withContext(Dispatchers.IO) { api.getBuildStatus(repoPath, sn) }

    suspend fun getBuildStageLog(
        repoPath: String,
        sn: String,
        pipelineId: String,
        stageId: String,
        status: String? = null,
    ): BuildStageLog = withContext(Dispatchers.IO) {
        val cacheKey = StageLogCacheKey(repoPath, sn, pipelineId, stageId)
        val generation = stageLogsCache.generation()
        stageLogsCache.get(cacheKey)?.let { return@withContext it }

        val log = api.getBuildStageLog(repoPath, sn, pipelineId, stageId)
        if (log.content.sumOf { it.length.toLong() } <= MAX_CACHED_STAGE_LOG_CHARACTERS) {
            val cacheStatus = log.status.ifBlank { status.orEmpty() }
            stageLogsCache.put(cacheKey, log, buildCacheTtl(cacheStatus), generation)
        }
        log
    }

    fun clearBuildCache() {
        buildSummariesCache.clear()
        buildDetailsCache.clear()
        stageLogsCache.clear()
    }

    /** 登录会话结束后清理所有账户相关缓存，正常令牌续期无需清理。 */
    fun clearSessionCache() {
        currentUserRequest.clear()
        reposRequest.clear()
        clearBuildCache()
    }

    suspend fun startBuild(repoPath: String, branch: String? = null): Build =
        withContext(Dispatchers.IO) {
            api.startBuild(repoPath, StartBuildRequest(branch = branch))
        }

    suspend fun getPackages(slug: String): List<Package> =
        withContext(Dispatchers.IO) { api.getPackages(slug) }

    suspend fun searchRepos(query: String): List<Repo> =
        withContext(Dispatchers.IO) { api.searchRepos(query) }

    private companion object {
        const val ACCOUNT_CACHE_TTL_NANOS = 30_000_000_000L
        const val MAX_CACHED_BUILD_SUMMARIES = 200
        const val MAX_CACHED_BUILD_DETAILS = 100
        const val MAX_CACHED_STAGE_LOGS = 12
        const val MAX_CACHED_STAGE_LOG_CHARACTERS = 256 * 1024L
        const val ACTIVE_BUILD_CACHE_TTL_NANOS = 5_000_000_000L
        val TERMINAL_BUILD_STATUSES = setOf(
            "success",
            "passed",
            "ok",
            "failed",
            "failure",
            "error",
            "canceled",
            "cancelled",
            "stopped",
            "skipped",
            "timeout",
            "timed_out",
            "terminated",
        )

        fun buildCacheTtl(status: String): Long =
            if (status.trim().lowercase() in TERMINAL_BUILD_STATUSES) {
                Long.MAX_VALUE
            } else {
                ACTIVE_BUILD_CACHE_TTL_NANOS
            }
    }
}

private data class BuildCacheKey(val repoPath: String, val sn: String)

private data class StageLogCacheKey(
    val repoPath: String,
    val sn: String,
    val pipelineId: String,
    val stageId: String,
)

private class BoundedExpiringCache<K, V>(private val maxEntries: Int) {
    private data class Entry<V>(val value: V, val insertedAtNanos: Long, val ttlNanos: Long)

    private val entries = LinkedHashMap<K, Entry<V>>(maxEntries, 0.75f, true)
    private var generation = 0L

    @Synchronized
    fun generation(): Long = generation

    @Synchronized
    fun get(key: K): V? {
        val entry = entries[key] ?: return null
        if (entry.ttlNanos != Long.MAX_VALUE && System.nanoTime() - entry.insertedAtNanos >= entry.ttlNanos) {
            entries.remove(key)
            return null
        }
        return entry.value
    }

    @Synchronized
    fun put(key: K, value: V, ttlNanos: Long, expectedGeneration: Long) {
        if (generation != expectedGeneration) return
        entries[key] = Entry(value, System.nanoTime(), ttlNanos)
        while (entries.size > maxEntries) {
            val eldest = entries.entries.iterator()
            eldest.next()
            eldest.remove()
        }
    }

    @Synchronized
    fun clear() {
        generation++
        entries.clear()
    }
}

/**
 * 列表接口统一按页读取。部分 CNB 列表会因为权限过滤返回不足一页，
 * 但后续页仍可能有数据，所以不能把“短页”直接当作结束条件。
 * 同时防止服务端忽略 page 参数造成死循环。
 */
internal suspend fun <T> loadAllPages(
    fetchPage: suspend (page: Int, pageSize: Int) -> List<T>
): List<T> {
    val pageSize = 20
    val allItems = mutableListOf<T>()
    var page = 1
    var previousPage: List<T>? = null

    repeat(MAX_PAGE_COUNT) {
        val currentPage = fetchPage(page, pageSize)
        if (currentPage.isEmpty() || currentPage == previousPage) return allItems

        allItems += currentPage
        previousPage = currentPage
        page += 1
    }
    return allItems
}

private const val MAX_PAGE_COUNT = 1000
private const val REPO_PAGE_SIZE = 100
private const val REPO_MINIMUM_ROLE = "Guest"

/** 合并“当前身份可见”和“个人主页”两套仓库结果，保持服务端权限边界。 */
internal fun mergeRepos(primary: List<Repo>, secondary: List<Repo>): List<Repo> {
    val result = LinkedHashMap<String, Repo>()
    (primary + secondary).forEach { repo ->
        val key = repo.id.takeIf { it != 0L }?.toString()
            ?: repo.path.ifBlank { repo.name }
        if (key.isNotBlank()) result.putIfAbsent(key, repo)
    }
    return result.values.toList()
}

internal fun decodeBase64Utf8(value: String): String {
    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    val normalized = value.filterNot(Char::isWhitespace)
    val bytes = ByteArray((normalized.length * 3) / 4 + 3)
    var accumulator = 0
    var bitCount = 0
    var byteCount = 0

    for (character in normalized) {
        if (character == '=') break
        val index = when {
            character in alphabet -> alphabet.indexOf(character)
            character == '-' -> 62
            character == '_' -> 63
            else -> error("无效的 Base64 内容")
        }
        accumulator = (accumulator shl 6) or index
        bitCount += 6
        if (bitCount >= 8) {
            bitCount -= 8
            bytes[byteCount++] = (accumulator shr bitCount).toByte()
            accumulator = if (bitCount == 0) 0 else accumulator and ((1 shl bitCount) - 1)
        }
    }

    return bytes.copyOf(byteCount).toString(Charsets.UTF_8)
}

/** 局部接口失败可降级，但取消必须传递到所有在途请求。 */
private suspend fun <T> requestResult(request: suspend () -> T): Result<T> = try {
    Result.success(request())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Exception) {
    Result.failure(error)
}

private fun Build.withRepoPath(repoPath: String): Build =
    if (displayRepoPath.isNullOrBlank()) copy(repo_path = repoPath, repo_path_snake = null) else this
