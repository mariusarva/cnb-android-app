package top.maimaioo.cnbapp.android.repository

import top.maimaioo.cnbapp.android.data.model.*
import top.maimaioo.cnbapp.android.network.CNBApiService
import top.maimaioo.cnbapp.android.network.ChangedFile
import top.maimaioo.cnbapp.android.network.CreateCommentRequest
import top.maimaioo.cnbapp.android.network.CreateIssueRequest
import top.maimaioo.cnbapp.android.network.StartBuildRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics

/**
 * CNB 数据仓库：对 API 服务做轻量封装，统一 IO 线程调度。
 */
class CNBApiRepository(private val api: CNBApiService) {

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

    suspend fun getBuildLogs(repoPath: String): List<Build> = withContext(Dispatchers.IO) {
        val pageSize = 30
        val allBuilds = mutableListOf<Build>()
        var page = 1
        var previousPage: List<Build>? = null
        var expectedTotal = 0

        while (true) {
            val response = api.getBuildLogs(repoPath, page = page, pageSize = pageSize)
            val currentPage = response.data
            expectedTotal = maxOf(expectedTotal, response.total)
            if (currentPage.isEmpty() || currentPage == previousPage) break

            allBuilds += currentPage
            if ((expectedTotal > 0 && allBuilds.size >= expectedTotal) || currentPage.size < pageSize) {
                break
            }
            previousPage = currentPage
            page += 1
        }
        allBuilds
    }

    suspend fun getBuildDetails(repoPath: String, sn: String): Build = withContext(Dispatchers.IO) {
        // 历史接口提供构建元数据，状态接口只提供状态和子流水线进度，两者需要合并。
        val historyResult = runCatching {
            api.getBuildLogs(repoPath, sn = sn, page = 1, pageSize = 1).data.firstOrNull()
        }
        val statusResult = runCatching { api.getBuildStatus(repoPath, sn) }
        val history = historyResult.getOrNull()
        val status = statusResult.getOrNull()

        if (history == null && status == null) {
            throw historyResult.exceptionOrNull()
                ?: statusResult.exceptionOrNull()
                ?: IllegalStateException("构建详情为空")
        }

        val base = history ?: Build(sn = sn, repo_path = repoPath)
        base.copy(
            status = status?.status?.takeIf(String::isNotBlank) ?: base.status,
            pipeline_statuses = status?.pipelines_status.orEmpty(),
        )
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
        api.getBuildStageLog(repoPath, pipelineId, stageId, sn, status)
    }

    suspend fun startBuild(repoPath: String, branch: String? = null): Build =
        withContext(Dispatchers.IO) {
            api.startBuild(repoPath, StartBuildRequest(branch = branch))
        }

    suspend fun getPackages(slug: String): List<Package> =
        withContext(Dispatchers.IO) { api.getPackages(slug) }

    suspend fun searchRepos(query: String): List<Repo> =
        withContext(Dispatchers.IO) { api.searchRepos(query) }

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
