package top.maimaioo.cnbapp.android.repository

import top.maimaioo.cnbapp.android.data.model.*
import top.maimaioo.cnbapp.android.network.CNBApiService
import top.maimaioo.cnbapp.android.network.ChangedFile
import top.maimaioo.cnbapp.android.network.CreateCommentRequest
import top.maimaioo.cnbapp.android.network.CreateIssueRequest
import top.maimaioo.cnbapp.android.network.StartBuildRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics

/**
 * CNB 数据仓库：对 API 服务做轻量封装，统一 IO 线程调度。
 */
class CNBApiRepository(private val api: CNBApiService) {

    private val buildDetailsCache = BoundedExpiringCache<BuildCacheKey, Build>(MAX_CACHED_BUILD_DETAILS)
    private val stageLogsCache = BoundedExpiringCache<StageLogCacheKey, BuildStageLog>(MAX_CACHED_STAGE_LOGS)

    suspend fun getCurrentUser(): User = withContext(Dispatchers.IO) { api.getCurrentUser() }

    suspend fun getMyGroups(): List<Group> = withContext(Dispatchers.IO) { api.getMyGroups() }

    suspend fun getMyRepos(): List<Repo> = withContext(Dispatchers.IO) {
        val visibleRepos = loadAllPages { page, pageSize ->
            api.getMyRepos(page = page, pageSize = REPO_PAGE_SIZE, role = REPO_MINIMUM_ROLE)
        }
        val currentUser = runCatching { api.getCurrentUser() }.getOrNull()
        val profileRepos = runCatching {
            val username = currentUser?.username?.takeIf(String::isNotBlank)
            ?: return@runCatching emptyList()
            loadAllPages { page, pageSize ->
                api.getUserRepos(
                    username,
                    page = page,
                    pageSize = REPO_PAGE_SIZE,
                    role = REPO_MINIMUM_ROLE,
                )
            }
        }.getOrElse { emptyList() }

        val mergedRepos = mergeRepos(visibleRepos, profileRepos)
        AppDiagnostics.record(
            "repos",
            "仓库列表 visible=${visibleRepos.size} profile=${profileRepos.size} merged=${mergedRepos.size} " +
                "server_count=${currentUser?.repoCount ?: 0}",
        )
        mergedRepos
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
        require(limit > 0) { "构建记录数量必须大于 0" }
        api.getBuildLogs(repoPath, page = 1, pageSize = limit).data
    }

    suspend fun getBuildDetails(repoPath: String, sn: String): Build = withContext(Dispatchers.IO) {
        val cacheKey = BuildCacheKey(repoPath, sn)
        buildDetailsCache.get(cacheKey)?.let { return@withContext it }

        // 历史接口提供构建元数据，状态接口只提供状态和子流水线进度，两者需要合并。
        val (historyResult, statusResult) = coroutineScope {
            val history = async {
                runCatching { api.getBuildLogs(repoPath, sn = sn, page = 1, pageSize = 1).data.firstOrNull() }
            }
            val status = async {
                runCatching { api.getBuildStatus(repoPath, sn) }
            }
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
            pipeline_statuses = status?.pipelines_status.orEmpty(),
        )
        buildDetailsCache.put(cacheKey, build, buildCacheTtl(build.status))
        build
    }

    suspend fun getBuildStatus(repoPath: String, sn: String): BuildStatusResponse =
        withContext(Dispatchers.IO) { api.getBuildStatus(repoPath, sn) }

    suspend fun getBuildStageLog(
        repoPath: String,
        pipelineId: String,
        stageId: String,
        sn: String,
        status: String?,
    ): BuildStageLog = withContext(Dispatchers.IO) {
        val cacheKey = StageLogCacheKey(repoPath, sn, pipelineId, stageId)
        stageLogsCache.get(cacheKey)?.let { return@withContext it }

        val log = api.getBuildStageLog(repoPath, pipelineId, stageId, sn, status)
        if (log.content.sumOf { it.length.toLong() } <= MAX_CACHED_STAGE_LOG_CHARACTERS) {
            val cacheStatus = log.status.ifBlank { status.orEmpty() }
            stageLogsCache.put(cacheKey, log, buildCacheTtl(cacheStatus))
        }
        log
    }

    fun clearBuildCache() {
        buildDetailsCache.clear()
        stageLogsCache.clear()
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
    fun put(key: K, value: V, ttlNanos: Long) {
        entries[key] = Entry(value, System.nanoTime(), ttlNanos)
        while (entries.size > maxEntries) {
            val eldest = entries.entries.iterator()
            eldest.next()
            eldest.remove()
        }
    }

    @Synchronized
    fun clear() {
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
