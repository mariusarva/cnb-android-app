package top.maimaioo.cnbapp.android.network

import top.maimaioo.cnbapp.android.data.model.*
import retrofit2.http.*
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * CNB Open API 服务接口。
 * 覆盖：用户、组织、仓库、Issue、PR、代码、提交、分支、Tag、流水线、制品库、搜索等。
 */
interface CNBApiService {

    // ============ 用户 ============
    @GET("user")
    suspend fun getCurrentUser(): User

    @GET("user/groups")
    suspend fun getMyGroups(
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<Group>

    @GET("user/repos")
    suspend fun getMyRepos(
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20,
        @Query("role") role: String = "Guest"
    ): List<Repo>

    @GET("user/issues")
    suspend fun getMyIssues(
        @Query("state") state: String? = null,
        @Query("filter") filter: String = "assigned",
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<Issue>

    @GET("user/stared-repos")
    suspend fun getMyStaredRepos(
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<Repo>

    /** CNB 以 NPC 标记筛选用户已 Star 的 NPC 仓库。 */
    @GET("user/stared-repos")
    suspend fun getStarredNpcRepos(
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 100,
        @Query("flags") flags: String = "NPC",
    ): List<NpcStarredRepo>

    @GET("users/{username}")
    suspend fun getUser(@Path("username") username: String): User

    @GET("users/{username}/repos")
    suspend fun getUserRepos(
        @Path("username") username: String,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20,
        @Query("role") role: String = "Guest"
    ): List<Repo>

    // ============ 组织 ============
    @GET("{group}")
    suspend fun getGroup(@Path(value = "group", encoded = true) group: String): Group

    @GET("{slug}/-/sub-groups")
    suspend fun getSubGroups(@Path(value = "slug", encoded = true) slug: String): List<Group>

    @GET("{slug}/-/repos")
    suspend fun getGroupRepos(
        @Path(value = "slug", encoded = true) slug: String,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<Repo>

    @GET("{slug}/-/list-members")
    suspend fun getGroupMembers(
        @Path(value = "slug", encoded = true) slug: String,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<User>

    // ============ 仓库 ============
    @GET("{repo}")
    suspend fun getRepo(@Path(value = "repo", encoded = true) repo: String): Repo

    /** HEAD 接口返回仓库实际默认分支；仓库基本信息接口不保证包含此字段。 */
    @GET("{repo}/-/git/head")
    suspend fun getHead(@Path(value = "repo", encoded = true) repo: String): Branch

    @GET("{repo}/-/git/branches")
    suspend fun getBranches(
        @Path(value = "repo", encoded = true) repo: String,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20,
    ): List<Branch>

    @GET("{repo}/-/git/tags")
    suspend fun getTags(
        @Path(value = "repo", encoded = true) repo: String,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20,
    ): List<top.maimaioo.cnbapp.android.data.model.Tag>

    @GET("{repo}/-/git/commits")
    suspend fun getCommits(
        @Path(value = "repo", encoded = true) repo: String,
        @Query("sha") sha: String? = null,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<Commit>

    @GET("{repo}/-/git/commits/{sha}")
    suspend fun getCommit(
        @Path(value = "repo", encoded = true) repo: String,
        @Path("sha") sha: String
    ): Commit

    @GET("{repo}/-/git/contents")
    suspend fun getContents(
        @Path(value = "repo", encoded = true) repo: String,
        @Query("ref") ref: String? = null
    ): ContentResponse

    @GET("{repo}/-/git/contents/{filePath}")
    suspend fun getContentsAtPath(
        @Path(value = "repo", encoded = true) repo: String,
        @Path(value = "filePath", encoded = true) filePath: String,
        @Query("ref") ref: String? = null
    ): ContentResponse

    @Headers("Accept: text/plain")
    @GET("{repo}/-/git/raw/{refWithPath}")
    suspend fun getRawFile(
        @Path(value = "repo", encoded = true) repo: String,
        @Path(value = "refWithPath", encoded = true) refWithPath: String
    ): okhttp3.ResponseBody

    /** 二进制必须流式读取，不能使用 text/plain 或经过 UTF-8 转换。 */
    @Streaming
    @Headers("Accept: application/octet-stream")
    @GET("{repo}/-/git/raw/{refWithPath}")
    suspend fun getRawFileForPreview(
        @Path(value = "repo", encoded = true) repo: String,
        @Path(value = "refWithPath", encoded = true) refWithPath: String,
        @Query("max_in_byte") maxBytes: Int,
    ): okhttp3.ResponseBody

    @GET("{repo}/-/git/compare/{baseHead}")
    suspend fun compare(
        @Path(value = "repo", encoded = true) repo: String,
        @Path("baseHead") baseHead: String
    ): CompareResult

    // ============ Issue ============
    @POST("{repo}/-/issues/{number}/comment-{kind}-asset-upload-url")
    suspend fun prepareIssueCommentAttachment(
        @Path(value = "repo", encoded = true) repo: String,
        @Path("number") number: Int,
        @Path("kind") kind: String,
        @Body request: IssueAttachmentRequest,
    ): IssueAttachmentUpload

    /** 通用附件上传使用 repo-notes:rw，PR 评论传图也不扩大为 repo-code:rw。 */
    @POST("{repo}/-/upload/files")
    suspend fun prepareFileAttachment(
        @Path(value = "repo", encoded = true) repo: String,
        @Body request: FileAttachmentRequest,
    ): FileAttachmentUpload

    @GET("{repo}/-/issues")
    suspend fun getIssues(
        @Path(value = "repo", encoded = true) repo: String,
        @Query("state") state: String? = null,
        @Query("labels") labels: String? = null,
        @Query("assignees") assignees: String? = null,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<Issue>

    @GET("{repo}/-/issues/{number}")
    suspend fun getIssue(
        @Path(value = "repo", encoded = true) repo: String,
        @Path("number") number: Int
    ): Issue

    /** 预留创建接口，需要 repo-issue:rw；当前 App 的管理入口保持只读。 */
    @POST("{repo}/-/issues")
    suspend fun createIssue(
        @Path(value = "repo", encoded = true) repo: String,
        @Body body: CreateIssueRequest
    ): Issue

    @PATCH("{repo}/-/issues/{number}")
    suspend fun updateIssue(
        @Path(value = "repo", encoded = true) repo: String,
        @Path("number") number: Int,
        @Body body: UpdateIssueRequest
    ): Issue

    /** 完整替换处理人列表；空数组表示移除全部处理人。 */
    @PATCH("{repo}/-/issues/{number}/assignees")
    suspend fun setIssueAssignees(
        @Path(value = "repo", encoded = true) repo: String,
        @Path("number") number: Int,
        @Body body: SetIssueAssigneesRequest
    ): Issue

    /** 官方标签写入响应结构不统一，成功后由数据仓库回读 Issue。 */
    @PUT("{repo}/-/issues/{number}/labels")
    suspend fun setIssueLabels(
        @Path(value = "repo", encoded = true) repo: String,
        @Path("number") number: Int,
        @Body body: SetIssueLabelsRequest
    )

    @DELETE("{repo}/-/issues/{number}/labels")
    suspend fun clearIssueLabels(
        @Path(value = "repo", encoded = true) repo: String,
        @Path("number") number: Int,
    )

    @GET("{repo}/-/issues/{number}/comments")
    suspend fun getIssueComments(
        @Path(value = "repo", encoded = true) repo: String,
        @Path("number") number: Int,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<Note>

    @POST("{repo}/-/issues/{number}/comments")
    suspend fun createIssueComment(
        @Path(value = "repo", encoded = true) repo: String,
        @Path("number") number: Int,
        @Body body: CreateCommentRequest
    ): Note

    @GET("{repo}/-/labels")
    suspend fun getLabels(
        @Path(value = "repo", encoded = true) repo: String,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 100,
    ): List<Label>

    // ============ Pull Request ============
    @GET("{repo}/-/pulls")
    suspend fun getPulls(
        @Path(value = "repo", encoded = true) repo: String,
        @Query("state") state: String? = null,
        @Query("authors") authors: String? = null,
        @Query("assignees") assignees: String? = null,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20,
        @Query("updated_time_begin") updatedTimeBegin: String? = null,
    ): List<PullRequest>

    @GET("{repo}/-/pulls/{number}")
    suspend fun getPull(
        @Path(value = "repo", encoded = true) repo: String,
        @Path("number") number: Int
    ): PullRequest

    /** 预留创建接口：路径为目标仓库，head_repo 指定跨仓库 PR 的源仓库；需 repo-pr:rw。 */
    @POST("{repo}/-/pulls")
    suspend fun createPull(
        @Path(value = "repo", encoded = true) repo: String,
        @Body body: CreatePullRequest,
    ): PullRequest

    /** 预留关闭接口：PATCH state=closed；与合并接口分开，需 repo-pr:rw。 */
    @PATCH("{repo}/-/pulls/{number}")
    suspend fun updatePull(
        @Path(value = "repo", encoded = true) repo: String,
        @Path("number") number: Int,
        @Body body: UpdatePullRequest,
    ): PullRequest

    @GET("{repo}/-/pulls/{number}/commits")
    suspend fun getPullCommits(
        @Path(value = "repo", encoded = true) repo: String,
        @Path("number") number: Int,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 100,
    ): List<Commit>

    @GET("{repo}/-/pulls/{number}/files")
    suspend fun getPullFiles(
        @Path(value = "repo", encoded = true) repo: String,
        @Path("number") number: Int
    ): List<ChangedFile>

    @GET("{repo}/-/pulls/{number}/comments")
    suspend fun getPullComments(
        @Path(value = "repo", encoded = true) repo: String,
        @Path("number") number: Int,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<Note>

    @POST("{repo}/-/pulls/{number}/comments")
    suspend fun createPullComment(
        @Path(value = "repo", encoded = true) repo: String,
        @Path("number") number: Int,
        @Body body: CreateCommentRequest
    ): Note

    @POST("{repo}/-/pulls/{number}/merge")
    suspend fun mergePull(
        @Path(value = "repo", encoded = true) repo: String,
        @Path("number") number: Int
    ): PullRequest

    // ============ 流水线 / 构建 ============
    @POST("{repo}/-/build/start")
    suspend fun startBuild(
        @Path(value = "repo", encoded = true) repo: String,
        @Body body: StartBuildRequest
    ): Build

    @GET("{repo}/-/build/status/{sn}")
    suspend fun getBuildStatus(
        @Path(value = "repo", encoded = true) repo: String,
        @Path("sn") sn: String
    ): BuildStatusResponse

    // GetBuildStage：构建号、流水线和阶段 ID 均为路径参数。
    @GET("{repo}/-/build/logs/stage/{sn}/{pipelineId}/{stageId}")
    suspend fun getBuildStageLog(
        @Path(value = "repo", encoded = true) repo: String,
        @Path("sn") sn: String,
        @Path("pipelineId") pipelineId: String,
        @Path("stageId") stageId: String,
    ): BuildStageLog

    @GET("{repo}/-/build/logs")
    suspend fun getBuildLogs(
        @Path(value = "repo", encoded = true) repo: String,
        @Query("createTime") createTime: String? = null,
        @Query("endTime") endTime: String? = null,
        @Query("event") event: String? = null,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 30,
        @Query("sha") sha: String? = null,
        @Query("sn") sn: String? = null,
        @Query("sourceRef") sourceRef: String? = null,
        @Query("status") status: String? = null,
        @Query("targetRef") targetRef: String? = null,
        @Query("userId") userId: String? = null,
        @Query("userName") userName: String? = null,
    ): BuildLogsResponse

    @POST("{repo}/-/build/stop/{sn}")
    suspend fun stopBuild(
        @Path(value = "repo", encoded = true) repo: String,
        @Path("sn") sn: String
    ): Build

    // ============ 制品库 ============
    @GET("{slug}/-/packages")
    suspend fun getPackages(
        @Path(value = "slug", encoded = true) slug: String,
        @Query("type") type: String? = null,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<Package>

    // ============ 搜索 ============
    @GET("search/public-repos")
    suspend fun searchRepos(
        @Query("q") query: String,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<Repo>

    // ============ Release ============
    @GET("{repo}/-/releases")
    suspend fun getReleases(
        @Path(value = "repo", encoded = true) repo: String,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<CnbRelease>

    @GET("{repo}/-/releases/tags/{tag}")
    suspend fun getReleaseByTag(
        @Path(value = "repo", encoded = true) repo: String,
        @Path(value = "tag", encoded = true) tag: String
    ): CnbRelease
}

// ============ 请求体定义 ============
@Serializable
data class CreateIssueRequest(
    val title: String,
    @SerialName("body") val description: String? = null,
    val labels: List<String>? = null,
    val assignees: List<String>? = null
)

/** Issue 关闭必须明确原因；重开原因不能用于关闭。 */
enum class IssueCloseReason(val apiValue: String) {
    COMPLETED("completed"), NOT_PLANNED("not_planned"),
}

/** 同仓库 PR 可省略 head_repo；base 属于请求路径指定的目标仓库。 */
@Serializable
data class CreatePullRequest(
    val title: String,
    val head: String,
    val base: String,
    val body: String? = null,
    @SerialName("head_repo") val headRepo: String? = null,
)

/** 官方 PATCH 支持部分更新，关闭时只传 state，保留原标题与描述。 */
@Serializable
data class UpdatePullRequest(
    val title: String? = null,
    val body: String? = null,
    val state: String? = null,
)

@Serializable
data class UpdateIssueRequest(
    val title: String? = null,
    @SerialName("body") val description: String? = null,
    val state: String? = null,
    @SerialName("state_reason") val stateReason: String? = null,
    val priority: String? = null,
    @SerialName("start_date") val startDate: String? = null,
    @SerialName("end_date") val endDate: String? = null,
)

@Serializable
data class SetIssueAssigneesRequest(val assignees: List<String>)

@Serializable
data class SetIssueLabelsRequest(val labels: List<String>)

@Serializable
data class CreateCommentRequest(
    val body: String,
    /** 仅本条评论开启 NPC 工作模式，服务端校验仓库开发者权限。 */
    @SerialName("work_mode") val workMode: Boolean = false,
)

@Serializable
data class StartBuildRequest(
    @SerialName("pipeline_name") val pipelineName: String? = null,
    val branch: String? = null
)

// ============ 补充模型 ============
@Serializable
data class CompareResult(
    val commits: List<Commit> = emptyList(),
    val additions: Int = 0,
    val deletions: Int = 0,
    val changed_files: Int = 0,
    val status: String? = null
)

@Serializable
data class ChangedFile(
    val filename: String = "",
    val status: String? = null,
    val additions: Int? = null,
    val deletions: Int? = null,
    val patch: String? = null
)

@Serializable
data class Release(
    val id: Long = 0,
    val tag_name: String = "",
    val name: String? = null,
    val description: String? = null,
    val author: User? = null,
    val created_at: String? = null,
    val published_at: String? = null,
    val assets: List<ReleaseAsset> = emptyList()
)

@Serializable
data class ReleaseAsset(
    val id: Long = 0,
    val name: String = "",
    val size: Long = 0,
    val download_count: Long = 0,
    val download_url: String? = null
)
