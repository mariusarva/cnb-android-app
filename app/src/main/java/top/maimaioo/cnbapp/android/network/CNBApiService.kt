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
        @Query("page_size") pageSize: Int = 20
    ): List<Repo>

    @GET("user/issues")
    suspend fun getMyIssues(
        @Query("state") state: String? = null,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<Issue>

    @GET("user/stared-repos")
    suspend fun getMyStaredRepos(
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<Repo>

    @GET("users/{username}")
    suspend fun getUser(@Path("username") username: String): User

    @GET("users/{username}/repos")
    suspend fun getUserRepos(
        @Path("username") username: String,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<Repo>

    // ============ 组织 ============
    @GET("{group}")
    suspend fun getGroup(@Path("group") group: String): Group

    @GET("{slug}/-/sub-groups")
    suspend fun getSubGroups(@Path("slug") slug: String): List<Group>

    @GET("{slug}/-/repos")
    suspend fun getGroupRepos(
        @Path("slug") slug: String,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<Repo>

    @GET("{slug}/-/list-members")
    suspend fun getGroupMembers(
        @Path("slug") slug: String,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<User>

    // ============ 仓库 ============
    @GET("{repo}")
    suspend fun getRepo(@Path("repo") repo: String): Repo

    @GET("{repo}/-/git/branches")
    suspend fun getBranches(@Path("repo") repo: String): List<Branch>

    @GET("{repo}/-/git/tags")
    suspend fun getTags(@Path("repo") repo: String): List<top.maimaioo.cnbapp.android.data.model.Tag>

    @GET("{repo}/-/git/commits")
    suspend fun getCommits(
        @Path("repo") repo: String,
        @Query("ref") ref: String? = null,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<Commit>

    @GET("{repo}/-/git/commits/{sha}")
    suspend fun getCommit(
        @Path("repo") repo: String,
        @Path("sha") sha: String
    ): Commit

    @GET("{repo}/-/git/contents")
    suspend fun getContents(
        @Path("repo") repo: String,
        @Query("ref") ref: String? = null,
        @Query("path") path: String? = null
    ): List<ContentItem>

    @GET("{repo}/-/git/raw/{refWithPath}")
    suspend fun getRawFile(
        @Path("repo") repo: String,
        @Path("refWithPath") refWithPath: String
    ): String

    @GET("{repo}/-/git/compare/{baseHead}")
    suspend fun compare(
        @Path("repo") repo: String,
        @Path("baseHead") baseHead: String
    ): CompareResult

    // ============ Issue ============
    @GET("{repo}/-/issues")
    suspend fun getIssues(
        @Path("repo") repo: String,
        @Query("state") state: String? = null,
        @Query("label") label: String? = null,
        @Query("assignee") assignee: String? = null,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<Issue>

    @GET("{repo}/-/issues/{number}")
    suspend fun getIssue(
        @Path("repo") repo: String,
        @Path("number") number: Int
    ): Issue

    @POST("{repo}/-/issues")
    suspend fun createIssue(
        @Path("repo") repo: String,
        @Body body: CreateIssueRequest
    ): Issue

    @PATCH("{repo}/-/issues/{number}")
    suspend fun updateIssue(
        @Path("repo") repo: String,
        @Path("number") number: Int,
        @Body body: UpdateIssueRequest
    ): Issue

    @GET("{repo}/-/issues/{number}/comments")
    suspend fun getIssueComments(
        @Path("repo") repo: String,
        @Path("number") number: Int,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<Note>

    @POST("{repo}/-/issues/{number}/comments")
    suspend fun createIssueComment(
        @Path("repo") repo: String,
        @Path("number") number: Int,
        @Body body: CreateCommentRequest
    ): Note

    @GET("{repo}/-/labels")
    suspend fun getLabels(@Path("repo") repo: String): List<Label>

    // ============ Pull Request ============
    @GET("{repo}/-/pulls")
    suspend fun getPulls(
        @Path("repo") repo: String,
        @Query("state") state: String? = null,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<PullRequest>

    @GET("{repo}/-/pulls/{number}")
    suspend fun getPull(
        @Path("repo") repo: String,
        @Path("number") number: Int
    ): PullRequest

    @GET("{repo}/-/pulls/{number}/commits")
    suspend fun getPullCommits(
        @Path("repo") repo: String,
        @Path("number") number: Int
    ): List<Commit>

    @GET("{repo}/-/pulls/{number}/files")
    suspend fun getPullFiles(
        @Path("repo") repo: String,
        @Path("number") number: Int
    ): List<ChangedFile>

    @GET("{repo}/-/pulls/{number}/comments")
    suspend fun getPullComments(
        @Path("repo") repo: String,
        @Path("number") number: Int,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<Note>

    @POST("{repo}/-/pulls/{number}/comments")
    suspend fun createPullComment(
        @Path("repo") repo: String,
        @Path("number") number: Int,
        @Body body: CreateCommentRequest
    ): Note

    @POST("{repo}/-/pulls/{number}/merge")
    suspend fun mergePull(
        @Path("repo") repo: String,
        @Path("number") number: Int
    ): PullRequest

    // ============ 流水线 / 构建 ============
    @POST("{repo}/-/build/start")
    suspend fun startBuild(
        @Path("repo") repo: String,
        @Body body: StartBuildRequest
    ): Build

    @GET("{repo}/-/build/status/{sn}")
    suspend fun getBuildStatus(
        @Path("repo") repo: String,
        @Path("sn") sn: String
    ): Build

    @GET("{repo}/-/build/logs")
    suspend fun getBuildLogs(
        @Path("repo") repo: String,
        @Query("pipeline_name") pipelineName: String? = null,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<Build>

    @POST("{repo}/-/build/stop/{sn}")
    suspend fun stopBuild(
        @Path("repo") repo: String,
        @Path("sn") sn: String
    ): Build

    // ============ 制品库 ============
    @GET("{slug}/-/packages")
    suspend fun getPackages(
        @Path("slug") slug: String,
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
        @Path("repo") repo: String,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 20
    ): List<Release>
}

// ============ 请求体定义 ============
@Serializable
data class CreateIssueRequest(
    val title: String,
    val description: String? = null,
    val labels: List<String>? = null,
    val assignees: List<String>? = null
)

@Serializable
data class UpdateIssueRequest(
    val title: String? = null,
    val description: String? = null,
    val state: String? = null
)

@Serializable
data class CreateCommentRequest(
    val body: String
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
    val additions: Int = 0,
    val deletions: Int = 0,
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
