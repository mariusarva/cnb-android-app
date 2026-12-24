package top.maimaioo.cnbapp.android.repository

import top.maimaioo.cnbapp.android.data.model.*
import top.maimaioo.cnbapp.android.network.CNBApiService
import top.maimaioo.cnbapp.android.network.ChangedFile
import top.maimaioo.cnbapp.android.network.CreateCommentRequest
import top.maimaioo.cnbapp.android.network.CreateIssueRequest
import top.maimaioo.cnbapp.android.network.CreatePullRequest
import top.maimaioo.cnbapp.android.network.IssueCloseReason
import top.maimaioo.cnbapp.android.network.SetIssueAssigneesRequest
import top.maimaioo.cnbapp.android.network.SetIssueLabelsRequest
import top.maimaioo.cnbapp.android.network.StartBuildRequest
import top.maimaioo.cnbapp.android.network.UpdateIssueRequest
import top.maimaioo.cnbapp.android.network.UpdatePullRequest
import retrofit2.HttpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.toSafeDiagnosticIdentifier
import top.maimaioo.cnbapp.android.utils.CollaborationWriteAvailability
import top.maimaioo.cnbapp.android.utils.ISSUE_PRIORITIES
import top.maimaioo.cnbapp.android.utils.MAX_ISSUE_ASSIGNEES
import top.maimaioo.cnbapp.android.utils.MAX_ISSUE_LABELS
import top.maimaioo.cnbapp.android.utils.isValidIssueDate
import top.maimaioo.cnbapp.android.utils.isValidIssueStateChange

/** 写入已成功，但回读详情失败；调用方只能刷新详情，不能当作未保存而重试写入。 */
class IssueMutationReadbackException(cause: Throwable) :
    Exception("标签已保存，但详情未能同步，请刷新后查看", cause)

/** 只保存脱敏请求标识，不保留包含认证请求的 HTTP response。 */
class PullRequestRepositoryUnavailableException(val requestId: String?) :
    Exception("仓库 PR 接口不可用（HTTP 404）")

/**
 * CNB 数据仓库：对 API 服务做轻量封装，统一 IO 线程调度。
 */
class CNBApiRepository(
    private val api: CNBApiService,
    npcSettingsCache: NpcSettingsCache = InMemoryNpcSettingsCache(),
    pullPageStore: RequestCacheStore<PullRequestPageKey, List<PullRequest>>? = null,
) {

    val npcCatalog = NpcCatalogRepository(api, npcSettingsCache)
    private val pullRequestGate = PullRequestRequestGate()
    private val unavailablePullRepositories = BoundedExpiringCache<String, PullRequestRepositoryUnavailableException>(200)
    private val pullPages = KeyedCachedRequest<PullRequestPageKey, List<PullRequest>>(
        200, PR_LIST_TTL_NANOS, PR_LIST_RETENTION_NANOS, store = pullPageStore,
    )
    private val pullDetails = KeyedCachedRequest<PullRequestKey, PullRequest>(100, PR_DETAIL_TTL_NANOS)
    private val pullSummaries = BoundedExpiringCache<PullRequestKey, PullRequest>(200)
    private val pullFiles = KeyedCachedRequest<PullRequestKey, List<ChangedFile>>(12, PR_CONTENT_TTL_NANOS,
        cacheable = { files -> files.sumOf { it.patch?.length?.toLong() ?: 0L } <= 1024 * 1024L })
    private val pullCommits = KeyedCachedRequest<PullRequestKey, List<Commit>>(40, PR_CONTENT_TTL_NANOS)

    private val currentUserRequest = CachedRequest<User>(ACCOUNT_CACHE_TTL_NANOS)
    private val reposRequest = CachedRequest<List<Repo>>(ACCOUNT_CACHE_TTL_NANOS)
    private val repoDetails = KeyedCachedRequest<String, Repo>(100, PR_DETAIL_TTL_NANOS, diagnosticCategory = "repo-cache")
    private val repoHeads = KeyedCachedRequest<String, Branch>(100, PR_CONTENT_TTL_NANOS,
        cacheable = { it.name.isNotBlank() }, diagnosticCategory = "repo-cache")
    private val branchPages = KeyedCachedRequest<RepositoryPageKey, List<Branch>>(100, PR_CONTENT_TTL_NANOS, diagnosticCategory = "repo-cache")
    private val tagPages = KeyedCachedRequest<RepositoryPageKey, List<Tag>>(100, PR_CONTENT_TTL_NANOS, diagnosticCategory = "repo-cache")
    private val commitPages = KeyedCachedRequest<RepositoryPageKey, List<Commit>>(100, PR_CONTENT_TTL_NANOS, diagnosticCategory = "repo-cache")
    private val issuePages = KeyedCachedRequest<RepositoryPageKey, List<Issue>>(100, PR_DETAIL_TTL_NANOS, diagnosticCategory = "repo-cache")
    private val recentBuildsCache = BoundedExpiringCache<String, CachedRepoBuilds>(MAX_CACHED_BUILD_REPOSITORIES)
    private val buildSummariesCache = BoundedExpiringCache<BuildCacheKey, Build>(MAX_CACHED_BUILD_SUMMARIES)
    private val buildDetailsCache = BoundedExpiringCache<BuildCacheKey, Build>(MAX_CACHED_BUILD_DETAILS)
    private val stageLogsCache = BoundedExpiringCache<StageLogCacheKey, BuildStageLog>(MAX_CACHED_STAGE_LOGS)
    private val recentBuildRequests = SingleFlight<RecentBuildRequestKey, List<Build>>()
    private val buildDetailRequests = SingleFlight<BuildDetailsRequestKey, Build>()
    private val buildStatusRequests = SingleFlight<BuildCacheKey, BuildStatusResponse>()
    private val stageLogRequests = SingleFlight<StageLogCacheKey, BuildStageLog>()

    suspend fun getCurrentUser(): User = withContext(Dispatchers.IO) {
        currentUserRequest.get { api.getCurrentUser() }
    }

    /** 按用户名精确查询用户，供评论 @ 用户候选显式查找使用。 */
    suspend fun getUser(username: String): User = withContext(Dispatchers.IO) {
        api.getUser(username)
    }

    suspend fun getMyGroups(): List<Group> = withContext(Dispatchers.IO) {
        loadAllPages { page, pageSize -> api.getMyGroups(page, pageSize) }
            .distinctBy { it.path.ifBlank { it.name } }
    }

    suspend fun getMyRepos(forceRefresh: Boolean = false): List<Repo> = withContext(Dispatchers.IO) {
        reposRequest.get(forceRefresh) {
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

    suspend fun getMyIssues(state: String? = null): List<Issue> = withContext(Dispatchers.IO) {
        coroutineScope {
            val assigned = async { getMyAssignedIssues(state) }
            val created = async { getMyCreatedIssues(state) }
            (assigned.await() + created.await())
                .distinctBy { it.listIdentity }
                .sortedByDescending { it.created_at.orEmpty() }
        }
    }

    /** 复用账号仓库缓存，并补入 fork 的上游；跨仓 PR 保存在目标仓库。 */
    suspend fun getPullRequestRepoPaths(forceRefresh: Boolean = false): List<String> = withContext(Dispatchers.IO) {
        val generation = pullPages.generation()
        if (forceRefresh) {
            // 显式重试重新读取服务端目录，也重新验证旧路径；不按相似名称猜测新路径。
            reposRequest.clear()
            unavailablePullRepositories.clear()
        }
        val paths = pullRequestRepositoryPaths(getMyRepos())
        if (pullPages.generation() != generation) throw CancellationException("登录会话已切换")
        val visiblePaths = paths.toSet()
        pullPages.removeWhere(generation) { it.repoPath !in visiblePaths }
        paths
    }

    suspend fun getMyAssignedIssues(state: String? = null): List<Issue> =
        loadMyIssues(state, filter = "assigned")

    suspend fun getMyCreatedIssues(state: String? = null): List<Issue> =
        loadMyIssues(state, filter = "created")

    private suspend fun loadMyIssues(state: String?, filter: String): List<Issue> =
        withContext(Dispatchers.IO) {
            api.getMyIssues(state = state, filter = filter)
                .distinctBy { it.listIdentity }
                .sortedByDescending { it.created_at.orEmpty() }
        }

    suspend fun getMyStaredRepos(): List<Repo> = withContext(Dispatchers.IO) {
        loadAllPages { page, pageSize -> api.getMyStaredRepos(page = page, pageSize = pageSize) }
    }

    suspend fun getGroupRepos(slug: String): List<Repo> = withContext(Dispatchers.IO) {
        loadAllPages { page, pageSize -> api.getGroupRepos(slug, page = page, pageSize = pageSize) }
    }

    suspend fun getSubGroups(slug: String): List<Group> =
        withContext(Dispatchers.IO) { api.getSubGroups(slug) }

    fun getCachedRepo(repoPath: String): Repo? = repoDetails.peek(repoPath)

    suspend fun getRepo(repoPath: String, forceRefresh: Boolean = false): Repo = withContext(Dispatchers.IO) {
        val generation = repoHeads.generation()
        try {
            repoDetails.get(repoPath, forceRefresh) { api.getRepo(repoPath) }.also { repo ->
                if (repo.isSecretRepository) repoHeads.removeWhere(generation) { it == repoPath }
            }
        } catch (failure: HttpException) {
            if (failure.code() in setOf(401, 403, 404)) repoHeads.removeWhere(generation) { it == repoPath }
            throw failure
        }
    }

    /** 仅在确认非 Secret 后读取 HEAD，代码与提交共用按仓库隔离的有界缓存。 */
    suspend fun getDefaultBranch(repoPath: String, forceRefresh: Boolean = false): String? = withContext(Dispatchers.IO) {
        val repo = getRepo(repoPath)
        if (repo.isSecretRepository) return@withContext null
        repo.default_branch?.takeIf(String::isNotBlank)
            ?: repoHeads.get(repoPath, forceRefresh) { api.getHead(repoPath) }.name.takeIf(String::isNotBlank)
    }

    fun getCachedDefaultBranch(repoPath: String): String? {
        val repo = repoDetails.peek(repoPath)
        if (repo?.isSecretRepository == true) return null
        return repo?.default_branch?.takeIf(String::isNotBlank)
            ?: repoHeads.peek(repoPath)?.name?.takeIf(String::isNotBlank)
    }

    suspend fun getBranches(repoPath: String, page: Int = 1, pageSize: Int = 20, forceRefresh: Boolean = false): List<Branch> =
        withContext(Dispatchers.IO) {
            loadRepositoryPage(branchPages, RepositoryPageKey(repoPath, page, pageSize), forceRefresh) {
                api.getBranches(repoPath, page, pageSize)
            }
        }

    suspend fun getTags(repoPath: String, page: Int = 1, pageSize: Int = 20, forceRefresh: Boolean = false): List<Tag> =
        withContext(Dispatchers.IO) {
            loadRepositoryPage(tagPages, RepositoryPageKey(repoPath, page, pageSize), forceRefresh) {
                api.getTags(repoPath, page, pageSize)
            }
        }

    suspend fun getReleases(repoPath: String, page: Int = 1): List<CnbRelease> = withContext(Dispatchers.IO) {
        api.getReleases(repoPath, page = page, pageSize = 20)
    }

    suspend fun getReleaseByTag(repoPath: String, tag: String): CnbRelease = withContext(Dispatchers.IO) {
        val encodedTag = java.net.URLEncoder.encode(tag, "UTF-8").replace("+", "%20")
        api.getReleaseByTag(repoPath, encodedTag)
    }

    suspend fun getCommits(repoPath: String, ref: String? = null, page: Int = 1, pageSize: Int = 20, forceRefresh: Boolean = false): List<Commit> =
        withContext(Dispatchers.IO) {
            loadRepositoryPage(commitPages, RepositoryPageKey(repoPath, page, pageSize, ref), forceRefresh) {
                api.getCommits(repoPath, sha = ref, page = page, pageSize = pageSize)
            }
        }

    suspend fun getContents(repoPath: String, ref: String? = null, path: String? = null): List<ContentItem> =
        withContext(Dispatchers.IO) {
            val response = if (path.isNullOrBlank()) {
                api.getContents(repoPath, ref = ref)
            } else {
                api.getContentsAtPath(repoPath, path, ref = ref)
            }
            if (response.entries.isNotEmpty()) {
                response.entries
            } else if (response.type != "tree" && response.type != "empty" && response.name.isNotBlank()) {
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

    suspend fun getFilePreview(repoPath: String, ref: String?, path: String): RepositoryFile =
        withContext(Dispatchers.IO) {
            val response = api.getContentsAtPath(repoPath, path, ref = ref)
            require(response.size <= MAX_FILE_PREVIEW_BYTES) { "文件超过 20 MB，请在浏览器中查看" }
            // CNB 的 contents 响应会省略图片等二进制内容；用同一 ref 的 raw 接口补读。
            if (response.content == null || (response.content.isEmpty() && response.size > 0)) {
                val selectedRef = ref?.takeIf(String::isNotBlank) ?: getDefaultBranch(repoPath)
                    ?: error("无法确定文件所在分支")
                api.getRawFileForPreview(repoPath, "$selectedRef/$path", MAX_FILE_PREVIEW_BYTES).use { body ->
                    repositoryFilePreview(path, readFilePreviewBytes(body))
                }
            } else repositoryFilePreview(path, response)
        }

    /** 评论附件权限与 Issue/PR 管理写入开关独立，上传后仍须用户发送评论。 */
    suspend fun prepareCommentAttachment(target: CommentAttachmentTarget, name: String, size: Long,
        contentType: String): PreparedCommentAttachment = withContext(Dispatchers.IO) {
        require(target.repoPath.isNotBlank() && target.number > 0 && size > 0)
        if (target.pullRequest) {
            val response = api.prepareFileAttachment(target.repoPath,
                FileAttachmentRequest(name, size, mapOf("content_type" to contentType)))
            PreparedCommentAttachment(response.uploadUrl, response.assets.path)
        } else {
            val kind = if (contentType.startsWith("image/")) "image" else "file"
            val response = api.prepareIssueCommentAttachment(target.repoPath, target.number, kind,
                IssueAttachmentRequest(name, size, contentType))
            PreparedCommentAttachment(response.uploadUrl, response.assetLink)
        }
    }

    suspend fun getIssues(repoPath: String, state: String? = null, page: Int = 1, pageSize: Int = 20, forceRefresh: Boolean = false): List<Issue> =
        withContext(Dispatchers.IO) {
            loadRepositoryPage(issuePages, RepositoryPageKey(repoPath, page, pageSize, state), forceRefresh) {
                api.getIssues(repoPath, state = state, page = page, pageSize = pageSize)
            }
        }

    suspend fun getIssue(repoPath: String, number: Int): Issue =
        withContext(Dispatchers.IO) { api.getIssue(repoPath, number) }

    /** 预留创建操作，当前只读开关在发请求之前拦截；写入成功后失效该仓库分页。 */
    suspend fun createIssue(repoPath: String, title: String, description: String?): Issue =
        withContext(Dispatchers.IO) {
            CollaborationWriteAvailability.requireIssueWrite()
            require(title.isNotBlank()) { "Issue 标题不能为空" }
            val generation = issuePages.generation()
            api.createIssue(repoPath, CreateIssueRequest(title = title, description = description)).also {
                issuePages.removeWhere(generation) { it.repoPath == repoPath }
            }
        }

    /** 预留关闭操作，复用状态与原因校验；当前只读开关禁止真实写入。 */
    suspend fun closeIssue(repoPath: String, number: Int, reason: IssueCloseReason): Issue = withContext(Dispatchers.IO) {
        CollaborationWriteAvailability.requireIssueWrite()
        require(number > 0) { "Issue 编号必须大于 0" }
        val generation = issuePages.generation()
        updateIssue(repoPath, number, UpdateIssueRequest(state = "closed", stateReason = reason.apiValue)).also {
            issuePages.removeWhere(generation) { it.repoPath == repoPath }
        }
    }

    /** 仅提交需要修改的字段；日期是日历日期，不进行时区转换或推断清空语义。 */
    suspend fun updateIssue(repoPath: String, number: Int, request: UpdateIssueRequest): Issue =
        withContext(Dispatchers.IO) {
            require((request.state == null) == (request.stateReason == null)) {
                "Issue 状态与状态原因必须同时设置"
            }
            request.state?.let {
                require(isValidIssueStateChange(it, request.stateReason)) { "不支持的 Issue 状态或状态原因" }
            }
            request.priority?.let {
                require(it in ISSUE_PRIORITIES) { "不支持的 Issue 优先级" }
            }
            request.startDate?.let { require(isValidIssueDate(it)) { "Issue 日期必须是有效的 YYYY-MM-DD" } }
            request.endDate?.let { require(isValidIssueDate(it)) { "Issue 日期必须是有效的 YYYY-MM-DD" } }
            if (request.startDate != null && request.endDate != null) {
                require(request.startDate <= request.endDate) { "开始日期不能晚于截止日期" }
            }
            api.updateIssue(repoPath, number, request)
        }

    /** 处理人按用户名完整替换，资格由服务端校验，空列表表示清空。 */
    suspend fun setIssueAssignees(repoPath: String, number: Int, usernames: List<String>): Issue =
        withContext(Dispatchers.IO) {
            val assignees = usernames.map(String::trim).distinctBy { it.lowercase(java.util.Locale.ROOT) }
            require(assignees.size <= MAX_ISSUE_ASSIGNEES) { "Issue 最多支持 $MAX_ISSUE_ASSIGNEES 个处理人" }
            require(assignees.none(String::isBlank)) { "处理人用户名不能为空" }
            api.setIssueAssignees(repoPath, number, SetIssueAssigneesRequest(assignees))
        }

    /** 标签按名称完整替换；空列表使用官方明确支持的清空接口。 */
    suspend fun setIssueLabels(repoPath: String, number: Int, names: List<String>): Issue =
        withContext(Dispatchers.IO) {
            val labels = names.distinct()
            require(labels.size <= MAX_ISSUE_LABELS) { "Issue 最多支持 $MAX_ISSUE_LABELS 个标签" }
            require(labels.none(String::isBlank)) { "标签名称不能为空" }
            if (labels.isEmpty()) {
                api.clearIssueLabels(repoPath, number)
            } else {
                api.setIssueLabels(repoPath, number, SetIssueLabelsRequest(labels))
            }
            try {
                api.getIssue(repoPath, number)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                throw IssueMutationReadbackException(error)
            }
        }

    suspend fun getIssueComments(repoPath: String, number: Int, page: Int = 1, pageSize: Int = 100): List<Note> =
        withContext(Dispatchers.IO) { api.getIssueComments(repoPath, number, page, pageSize) }

    suspend fun createIssueComment(repoPath: String, number: Int, body: String, workMode: Boolean = false): Note =
        withContext(Dispatchers.IO) {
            api.createIssueComment(repoPath, number, CreateCommentRequest(body, workMode))
        }

    suspend fun getLabels(repoPath: String): List<Label> =
        withContext(Dispatchers.IO) {
            loadAllPages { page, _ -> api.getLabels(repoPath, page = page, pageSize = 100) }
                .distinctBy { it.name }
        }

    suspend fun getPulls(
        repoPath: String,
        state: String? = null,
        authors: String? = null,
        assignees: String? = null,
        page: Int = 1,
        pageSize: Int = 20,
        forceRefresh: Boolean = false,
        updatedTimeBegin: String? = null,
    ): List<PullRequest> = withContext(Dispatchers.IO) {
        pullPages.restore()
        val pageGeneration = pullPages.generation()
        val key = PullRequestPageKey(repoPath, state, authors, assignees, page, pageSize, updatedTimeBegin)
        val summaryGeneration = pullSummaries.generation()
        val unavailableGeneration = unavailablePullRepositories.generation()
        unavailablePullRepositories.get(repoPath)?.let { throw it }
        val pulls = try {
            pullPages.get(key, forceRefresh) {
                pullRequestGate.execute {
                    currentCoroutineContext().ensureActive()
                    if (pullPages.generation() != pageGeneration ||
                        unavailablePullRepositories.generation() != unavailableGeneration
                    ) throw CancellationException("PR 扫描已失效")
                    unavailablePullRepositories.get(repoPath)?.let { throw it }
                    try {
                        api.getPulls(
                            repoPath,
                            state = state,
                            authors = authors,
                            assignees = assignees,
                            page = page,
                            pageSize = pageSize,
                            updatedTimeBegin = updatedTimeBegin,
                        )
                    } catch (error: HttpException) {
                        if (error.code() == 404) {
                            currentCoroutineContext().ensureActive()
                            if (pullPages.generation() != pageGeneration ||
                                unavailablePullRepositories.generation() != unavailableGeneration
                            ) throw CancellationException("PR 扫描已失效")
                            val headers = error.response()?.headers()
                            val failure = PullRequestRepositoryUnavailableException(
                                (headers?.get("X-Request-ID") ?: headers?.get("X-Trace-ID")).toSafeDiagnosticIdentifier(),
                            )
                            // 在共享队列释放前标记，阻止同仓库已排队的另一归属/后续页继续请求。
                            unavailablePullRepositories.put(repoPath, failure, PR_UNAVAILABLE_TTL_NANOS, unavailableGeneration)
                            pullPages.removeWhere(pageGeneration) { it.repoPath == repoPath }
                            throw failure
                        }
                        throw error
                    }
                }
            }
        } catch (error: HttpException) {
            if (error.code() in listOf(401, 403, 404)) {
                pullPages.removeWhere(pageGeneration) { it.repoPath == repoPath }
            }
            throw error
        }
        if (unavailablePullRepositories.generation() != unavailableGeneration) {
            throw CancellationException("PR 扫描已失效")
        }
        unavailablePullRepositories.get(repoPath)?.let {
            // 防止另一归属查询在 404 清理之后才写回成功页。
            pullPages.removeWhere(pageGeneration) { key -> key.repoPath == repoPath }
            throw it
        }
        if (state == "all" && page == 1 && updatedTimeBegin == null) {
            // 旧版按状态分页仅供升级首屏展示，不能继续作为 all 查询的页码。
            pullPages.removeWhere(pageGeneration) {
                it.repoPath == repoPath && it.authors == authors && it.assignees == assignees &&
                    it.state in listOf("open", "closed")
            }
        }
        if (pulls.size < pageSize) {
            // 列表缩短后不能在下次启动重新展示原先的后续页。
            pullPages.removeWhere(pageGeneration) { it.page > page && it.copy(page = page) == key }
        }
        pulls.forEach { pull ->
            pull.number.toIntOrNull()?.let { number ->
                pullSummaries.put(
                    PullRequestKey(pull.targetRepoPath(repoPath), number), pull,
                    PR_RETENTION_NANOS, summaryGeneration,
                )
            }
        }
        pulls
    }

    /** 缓存仅属于当前登录会话；过期数据可先展示，网络回读仍按各接口的有效期执行。 */
    fun getCachedPullPages(): Map<PullRequestPageKey, List<PullRequest>> = pullPages.snapshot()

    /** 冷启动的加密文件读取在 IO 线程完成，先交付旧列表，再由列表扫描回读过期页。 */
    suspend fun restorePullListCache(): Map<PullRequestPageKey, List<PullRequest>> = withContext(Dispatchers.IO) {
        pullPages.restore()
        pullPages.snapshot()
    }

    fun getCachedPull(repoPath: String, number: Int): PullRequest? =
        pullDetails.peek(PullRequestKey(repoPath, number)) ?: pullSummaries.get(PullRequestKey(repoPath, number))

    fun getCachedPullFiles(repoPath: String, number: Int): List<ChangedFile>? = pullFiles.peek(PullRequestKey(repoPath, number))
    fun getCachedPullCommits(repoPath: String, number: Int): List<Commit>? = pullCommits.peek(PullRequestKey(repoPath, number))

    suspend fun getPull(repoPath: String, number: Int, forceRefresh: Boolean = false): PullRequest =
        withContext(Dispatchers.IO) {
            val key = PullRequestKey(repoPath, number)
            val summaryGeneration = pullSummaries.generation()
            try {
                pullDetails.get(key, forceRefresh) {
                    pullRequestGate.execute { api.getPull(repoPath, number) }
                }
            } catch (error: HttpException) {
                if (error.code() in listOf(401, 403, 404)) pullSummaries.remove(key, summaryGeneration)
                throw error
            }
        }

    /** 预留创建操作，路径为目标仓库；当前只读开关禁止请求，不自动重放写入。 */
    suspend fun createPull(repoPath: String, request: CreatePullRequest): PullRequest = withContext(Dispatchers.IO) {
        CollaborationWriteAvailability.requirePullRequestWrite()
        require(request.title.isNotBlank()) { "PR 标题不能为空" }
        require(request.head.isNotBlank() && request.base.isNotBlank()) { "PR 源分支和目标分支不能为空" }
        require(request.headRepo == null || request.headRepo.isNotBlank()) { "PR 源仓库不能为空" }
        pullPages.restore()
        val generation = pullPages.generation()
        pullRequestGate.execute {
            if (pullPages.generation() != generation) throw CancellationException("登录会话已切换")
            api.createPull(repoPath, request)
        }.also {
            pullPages.removeWhere(generation) { it.repoPath == repoPath }
        }
    }

    /** 预留关闭操作，仅修改状态；关闭不等于合并，复用 PR 队列并失效列表与详情缓存。 */
    suspend fun closePull(repoPath: String, number: Int): PullRequest = withContext(Dispatchers.IO) {
        CollaborationWriteAvailability.requirePullRequestWrite()
        require(number > 0) { "PR 编号必须大于 0" }
        pullPages.restore()
        val pageGeneration = pullPages.generation()
        val detailGeneration = pullDetails.generation()
        val summaryGeneration = pullSummaries.generation()
        val key = PullRequestKey(repoPath, number)
        pullRequestGate.execute {
            if (pullPages.generation() != pageGeneration) throw CancellationException("登录会话已切换")
            api.updatePull(repoPath, number, UpdatePullRequest(state = "closed"))
        }.also {
            pullPages.removeWhere(pageGeneration) { it.repoPath == repoPath }
            pullDetails.removeWhere(detailGeneration) { it == key }
            pullSummaries.remove(key, summaryGeneration)
        }
    }

    suspend fun getPullFiles(repoPath: String, number: Int, forceRefresh: Boolean = false): List<ChangedFile> =
        withContext(Dispatchers.IO) {
            pullFiles.get(PullRequestKey(repoPath, number), forceRefresh) {
                pullRequestGate.execute { api.getPullFiles(repoPath, number) }
            }
        }

    suspend fun getPullComments(
        repoPath: String,
        number: Int,
        page: Int = 1,
        pageSize: Int = 20,
    ): List<Note> = withContext(Dispatchers.IO) {
        pullRequestGate.execute { api.getPullComments(repoPath, number, page = page, pageSize = pageSize) }
    }

    suspend fun createPullComment(repoPath: String, number: Int, body: String, workMode: Boolean = false): Note =
        withContext(Dispatchers.IO) {
            pullRequestGate.execute { api.createPullComment(repoPath, number, CreateCommentRequest(body, workMode)) }
        }

    suspend fun getPullCommits(repoPath: String, number: Int, forceRefresh: Boolean = false): List<Commit> =
        withContext(Dispatchers.IO) {
            pullCommits.get(PullRequestKey(repoPath, number), forceRefresh) {
                // 只有完整分页成功才缓存；重复页或后续页失败不能产生“总提交数”。
                val commits = linkedMapOf<String, Commit>()
                var complete = false
                for (page in 1..MAX_PAGE_COUNT) {
                    val batch = pullRequestGate.execute {
                        api.getPullCommits(repoPath, number, page, PR_COMMIT_PAGE_SIZE)
                    }
                    if (batch.isEmpty()) {
                        complete = true
                        break
                    }
                    check(batch.all { it.id.isNotBlank() }) { "提交响应缺少 SHA，请稍后重试" }
                    val before = commits.size
                    batch.forEach { commits[it.id] = it }
                    check(commits.size > before) { "提交分页重复，请稍后重试" }
                }
                check(complete) { "提交分页过多，请稍后重试" }
                commits.values.toList()
            }
        }

    suspend fun getRecentBuilds(repoPath: String, limit: Int): List<Build> = withContext(Dispatchers.IO) {
        require(limit in 1..100) { "构建记录数量必须在 1 到 100 之间" }
        recentBuildRequests.execute(RecentBuildRequestKey(repoPath, limit)) {
            val generation = recentBuildsCache.generation()
            val summaryGeneration = buildSummariesCache.generation()
            val cached = recentBuildsCache.get(repoPath)
            val knownBuildIds = cached?.builds.orEmpty().mapNotNullTo(hashSetOf()) {
                it.sn.takeIf(String::isNotBlank)
            }
            val fetched = mutableListOf<Build>()

            if (cached == null) {
                api.getBuildLogs(repoPath, page = 1, pageSize = limit).data
                    .mapTo(fetched) { it.withRepoPath(repoPath) }
            } else {
                var page = 1
                var fetchedCount = 0
                var reachedKnownBoundary = false
                while (fetchedCount < limit && page <= MAX_INCREMENTAL_BUILD_PAGES && !reachedKnownBoundary) {
                    val pageSize = INCREMENTAL_BUILD_PAGE_SIZE
                    val response = api.getBuildLogs(repoPath, page = page, pageSize = pageSize)
                    val pageBuilds = response.data.map { it.withRepoPath(repoPath) }
                    if (pageBuilds.isEmpty()) break

                    fetched += pageBuilds
                    fetchedCount += pageBuilds.size
                    reachedKnownBoundary = pageBuilds.lastOrNull()?.sn?.let(knownBuildIds::contains) == true
                    val hasMorePages = response.total > page * pageSize
                    if (!hasMorePages && pageBuilds.size < pageSize) break
                    if (!hasMorePages && response.total > 0) break
                    page++
                }
            }

            // 首页只取一条时不能截断构建页已加载的共享缓存。
            val builds = mergeBuildLists(cached?.builds.orEmpty(), fetched, limit = maxOf(limit, cached?.builds?.size ?: 0))
            recentBuildsCache.put(
                repoPath,
                CachedRepoBuilds(builds = builds, updatedAtMillis = System.currentTimeMillis()),
                Long.MAX_VALUE,
                generation,
            )
            builds.forEach { build ->
                if (build.sn.isNotBlank()) {
                    buildSummariesCache.put(
                        BuildCacheKey(repoPath, build.sn),
                        build,
                        buildDetailsCacheTtl(build.status),
                        summaryGeneration,
                    )
                }
            }
            builds.take(limit)
        }
    }

    /** 获取列表页可立即展示的内存快照；没有快照时返回空列表并由调用方后台刷新。 */
    fun getCachedRecentBuilds(repoPaths: List<String>, limit: Int = 100): CachedRecentBuilds {
        val cached = repoPaths.distinct().mapNotNull(recentBuildsCache::get)
        return CachedRecentBuilds(
            builds = mergeBuildLists(emptyList(), cached.flatMap(CachedRepoBuilds::builds), limit = limit),
            updatedAtMillis = cached.minOfOrNull(CachedRepoBuilds::updatedAtMillis),
        )
    }

    /** 先显示列表中已有的构建信息，详情请求只补充阶段状态。 */
    fun getCachedBuild(repoPath: String, sn: String): Build? {
        val key = BuildCacheKey(repoPath, sn)
        return buildDetailsCache.get(key)
            ?: buildSummariesCache.get(key)
            ?: recentBuildsCache.get(repoPath)?.builds?.firstOrNull { it.sn == sn }
    }

    suspend fun getBuildDetails(repoPath: String, sn: String, forceRefresh: Boolean = false): Build = withContext(Dispatchers.IO) {
        val cacheKey = BuildCacheKey(repoPath, sn)
        if (!forceRefresh) buildDetailsCache.get(cacheKey)?.let { return@withContext it }
        buildDetailRequests.execute(BuildDetailsRequestKey(cacheKey, forceRefresh)) {
            val generation = buildDetailsCache.generation()
            val listGeneration = recentBuildsCache.generation()
            if (!forceRefresh) buildDetailsCache.get(cacheKey)?.let { return@execute it }
            val summary = if (forceRefresh) null else getCachedBuild(repoPath, sn)

            // 从列表进入时复用已知摘要；通过链接直接进入时并发读取历史和状态。
            val (historyResult, statusResult) = coroutineScope {
                val history = async {
                    requestResult {
                        summary ?: api.getBuildLogs(repoPath, sn = sn, page = 1, pageSize = 1).data.firstOrNull()
                    }
                }
                val status = async { requestResult { getBuildStatus(repoPath, sn) } }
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
                pipeline_statuses = status?.pipelines_status?.takeIf { it.isNotEmpty() }
                    ?: base.pipeline_statuses,
            ).withRepoPath(repoPath)
            if (history != null && status != null) {
                val ttl = buildDetailsCacheTtl(build.status)
                buildDetailsCache.put(cacheKey, build, ttl, generation)
                updateRecentBuild(repoPath, build, listGeneration)
            }
            build
        }
    }

    suspend fun getBuildStatus(repoPath: String, sn: String): BuildStatusResponse =
        withContext(Dispatchers.IO) {
            buildStatusRequests.execute(BuildCacheKey(repoPath, sn)) { api.getBuildStatus(repoPath, sn) }
        }

    /** 只刷新运行中构建的状态，并同步更新已缓存的摘要和详情。 */
    suspend fun refreshBuildStatus(build: Build): Build = withContext(Dispatchers.IO) {
        val repoPath = build.displayRepoPath?.takeIf(String::isNotBlank) ?: return@withContext build
        if (build.sn.isBlank()) return@withContext build

        val summaryGeneration = buildSummariesCache.generation()
        val detailGeneration = buildDetailsCache.generation()
        val listGeneration = recentBuildsCache.generation()
        val status = getBuildStatus(repoPath, build.sn)
        val refreshed = build.copy(
            status = status.status.takeIf(String::isNotBlank) ?: build.status,
            pipeline_statuses = status.pipelines_status.ifEmpty { build.pipeline_statuses },
        ).withRepoPath(repoPath)
        val key = BuildCacheKey(repoPath, build.sn)
        val cachedStatus = buildSummariesCache.get(key)
            ?: recentBuildsCache.get(repoPath)?.builds?.firstOrNull { it.sn == build.sn }
            ?: buildDetailsCache.get(key)
        val updated = if (
            cachedStatus != null &&
            isTerminalBuildStatus(cachedStatus.status) &&
            !isTerminalBuildStatus(refreshed.status)
        ) {
            refreshed.copy(
                status = cachedStatus.status,
                pipeline_statuses = cachedStatus.pipeline_statuses.ifEmpty { refreshed.pipeline_statuses },
            )
        } else {
            refreshed
        }
        buildSummariesCache.put(key, updated, buildDetailsCacheTtl(updated.status), summaryGeneration)
        buildDetailsCache.get(key)?.let {
            buildDetailsCache.put(key, updated, buildDetailsCacheTtl(updated.status), detailGeneration)
        }
        val cachedList = recentBuildsCache.get(repoPath)
        if (cachedList != null) updateRecentBuild(repoPath, updated, cachedList, listGeneration)
        updated
    }

    suspend fun getBuildStageLog(
        repoPath: String,
        sn: String,
        pipelineId: String,
        stageId: String,
        status: String? = null,
    ): BuildStageLog = withContext(Dispatchers.IO) {
        val cacheKey = StageLogCacheKey(repoPath, sn, pipelineId, stageId)
        stageLogsCache.get(cacheKey)?.let { return@withContext it }

        stageLogRequests.execute(cacheKey) {
            val generation = stageLogsCache.generation()
            stageLogsCache.get(cacheKey)?.let { return@execute it }
            val log = api.getBuildStageLog(repoPath, sn, pipelineId, stageId)
            if (log.content.sumOf { it.length.toLong() } <= MAX_CACHED_STAGE_LOG_CHARACTERS) {
                val cacheStatus = log.status.ifBlank { status.orEmpty() }
                stageLogsCache.put(cacheKey, log, stageLogCacheTtl(cacheStatus), generation)
            }
            log
        }
    }

    fun clearBuildCache() {
        recentBuildsCache.clear()
        buildSummariesCache.clear()
        buildDetailsCache.clear()
        stageLogsCache.clear()
    }

    /** 登录会话结束后清理所有账户相关缓存，正常令牌续期无需清理。 */
    fun clearSessionCache() {
        currentUserRequest.clear()
        reposRequest.clear()
        repoDetails.clear()
        repoHeads.clear()
        branchPages.clear()
        tagPages.clear()
        commitPages.clear()
        issuePages.clear()
        npcCatalog.clear()
        clearBuildCache()
        unavailablePullRepositories.clear()
        pullPages.clear()
        pullDetails.clear()
        pullSummaries.clear()
        pullFiles.clear()
        pullCommits.clear()
    }

    suspend fun startBuild(repoPath: String, branch: String? = null): Build = withContext(Dispatchers.IO) {
        val listGeneration = recentBuildsCache.generation()
        val summaryGeneration = buildSummariesCache.generation()
        val build = api.startBuild(repoPath, StartBuildRequest(branch = branch)).withRepoPath(repoPath)
        if (build.sn.isNotBlank()) {
            buildSummariesCache.put(
                BuildCacheKey(repoPath, build.sn),
                build,
                buildDetailsCacheTtl(build.status),
                summaryGeneration,
            )
            val cached = recentBuildsCache.get(repoPath)
            if (cached != null) {
                updateRecentBuild(repoPath, build, cached, listGeneration)
            }
        }
        build
    }

    suspend fun getPackages(slug: String): List<Package> =
        withContext(Dispatchers.IO) { api.getPackages(slug) }

    suspend fun searchRepos(query: String): List<Repo> =
        withContext(Dispatchers.IO) { api.searchRepos(query) }

    private suspend fun <T> loadRepositoryPage(
        cache: KeyedCachedRequest<RepositoryPageKey, List<T>>,
        key: RepositoryPageKey,
        forceRefresh: Boolean,
        fetch: suspend () -> List<T>,
    ): List<T> {
        val generation = cache.generation()
        return cache.get(key, forceRefresh) {
            val items = fetch()
            // 第一页网络更新或列表缩短时清掉旧后续页，不能拼接旧的分页快照。
            if (key.page == 1 || items.size < key.pageSize) {
                cache.removeWhere(generation) { it.page > key.page && it.copy(page = key.page) == key }
            }
            items
        }
    }

    private companion object {
        const val PR_COMMIT_PAGE_SIZE = 100
        const val PR_LIST_TTL_NANOS = 5 * 60_000_000_000L
        const val PR_UNAVAILABLE_TTL_NANOS = 30 * 60_000_000_000L
        const val PR_LIST_RETENTION_NANOS = 7 * 24 * 60 * 60_000_000_000L
        const val PR_DETAIL_TTL_NANOS = 60_000_000_000L
        const val PR_CONTENT_TTL_NANOS = 5 * 60_000_000_000L
        const val PR_RETENTION_NANOS = 60 * 60_000_000_000L
        const val ACCOUNT_CACHE_TTL_NANOS = 30_000_000_000L
        const val MAX_CACHED_BUILD_REPOSITORIES = 20
        const val MAX_CACHED_BUILD_SUMMARIES = 200
        const val MAX_CACHED_BUILD_DETAILS = 100
        const val MAX_CACHED_STAGE_LOGS = 12
        const val MAX_CACHED_STAGE_LOG_CHARACTERS = 256 * 1024L
        const val INCREMENTAL_BUILD_PAGE_SIZE = 20
        const val MAX_INCREMENTAL_BUILD_PAGES = 5
    }

    private fun updateRecentBuild(repoPath: String, build: Build) {
        updateRecentBuild(repoPath, build, recentBuildsCache.generation())
    }

    private fun updateRecentBuild(repoPath: String, build: Build, expectedGeneration: Long) {
        val cached = recentBuildsCache.get(repoPath) ?: return
        updateRecentBuild(repoPath, build, cached, expectedGeneration)
    }

    private fun updateRecentBuild(
        repoPath: String,
        build: Build,
        cached: CachedRepoBuilds,
        expectedGeneration: Long,
    ) {
        val updatedBuilds = mergeBuildLists(
            cached.builds,
            listOf(build),
            limit = RECENT_BUILD_CACHE_LIMIT,
        )
        recentBuildsCache.put(
            repoPath,
            CachedRepoBuilds(updatedBuilds, System.currentTimeMillis()),
            Long.MAX_VALUE,
            expectedGeneration,
        )
    }
}

private data class BuildCacheKey(val repoPath: String, val sn: String)

private data class RecentBuildRequestKey(val repoPath: String, val limit: Int)

private data class BuildDetailsRequestKey(val cacheKey: BuildCacheKey, val forceRefresh: Boolean)

private data class CachedRepoBuilds(val builds: List<Build>, val updatedAtMillis: Long)

data class CachedRecentBuilds(val builds: List<Build>, val updatedAtMillis: Long?)

private data class StageLogCacheKey(
    val repoPath: String,
    val sn: String,
    val pipelineId: String,
    val stageId: String,
)

private const val RECENT_BUILD_CACHE_LIMIT = 100

private fun mergeBuildLists(vararg buildLists: List<Build>, limit: Int): List<Build> {
    val buildsById = LinkedHashMap<Pair<String, String>, Build>()
    buildLists.asList().flatten().forEach { build ->
        val key = build.displayRepoPath.orEmpty() to build.sn
        if (key.second.isNotBlank()) buildsById[key] = build
    }
    return buildsById.values
        .sortedWith(compareByDescending<Build> { it.displayTime.orEmpty() }.thenByDescending { it.sn })
        .take(limit)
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
        if (key.isNotBlank()) {
            val existing = result[key]
            val preferred = existing ?: repo
            val latestCodeUpdate = listOfNotNull(existing?.lastUpdatedAt, repo.lastUpdatedAt)
                .mapNotNull { value -> top.maimaioo.cnbapp.android.utils.parseCnbTimestamp(value)?.let { value to it.time } }
                .maxByOrNull { it.second }?.first
            result[key] = preferred.copy(
                forkedFromRepo = preferred.forkedFromRepo?.takeIf { !it.path.isBlank() } ?: repo.forkedFromRepo,
                lastUpdatedAt = latestCodeUpdate,
            )
        }
    }
    return result.values.toList()
}

/** 只扩大查询的目标仓库集合，作者/处理人过滤仍由每次 PR 请求约束。 */
internal fun pullRequestRepositoryPaths(repos: List<Repo>): List<String> {
    val secretPaths = repos.filter(Repo::isSecretRepository).map { it.path }.toSet()
    return repos.asSequence()
        .filterNot(Repo::isSecretRepository)
        .flatMap { sequenceOf(it.path, it.forkedFromRepo?.path.orEmpty()) }
        .filter { it.isNotBlank() && it !in secretPaths }
        .distinct()
        .toList()
}

internal fun decodeBase64Utf8(value: String): String = decodeBase64Bytes(value).toString(Charsets.UTF_8)

internal fun decodeBase64Bytes(value: String): ByteArray {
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

    return bytes.copyOf(byteCount)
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

/** 分页缓存键保留所有服务端筛选，避免不同归属、状态和页码混用。 */
@kotlinx.serialization.Serializable
data class PullRequestPageKey(
    val repoPath: String,
    val state: String?,
    val authors: String?,
    val assignees: String?,
    val page: Int,
    val pageSize: Int,
    val updatedTimeBegin: String? = null,
)

private data class PullRequestKey(val repoPath: String, val number: Int)
