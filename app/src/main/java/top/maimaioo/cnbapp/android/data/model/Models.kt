package top.maimaioo.cnbapp.android.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** CNB 用户信息 */
@Serializable
data class User(
    val id: Long = 0,
    val username: String = "",
    val nickname: String = "",
    val name: String = "",
    val avatar: String? = null,
    val email: String? = null,
    val bio: String? = null,
    val website: String? = null,
    val company: String? = null,
    val location: String? = null,
    @SerialName("follower_count") val followerCount: Int = 0,
    @SerialName("following_count") val followingCount: Int = 0,
    @SerialName("repo_count") val repoCount: Int = 0,
    @SerialName("repository_count") val repositoryCount: Int = 0,
    val created_at: String? = null
)

/** 组织信息 */
@Serializable
data class Group(
    val id: Long = 0,
    val name: String = "",
    val path: String = "",
    val remark: String? = null,
    val description: String? = null,
    val avatar: String? = null,
    val website: String? = null,
    @SerialName("sub_group_count") val subGroupCount: Int = 0,
    @SerialName("sub_repo_count") val subRepoCount: Int = 0,
    @SerialName("member_count") val memberCount: Int = 0,
    @SerialName("access_role") val accessRole: String? = null,
    @SerialName("has_sub_group") val hasSubGroup: Boolean = false
)

/** 仓库信息 */
@Serializable
data class Repo(
    val id: Long = 0,
    val name: String = "",
    val path: String = "",
    val description: String? = null,
    val language: String? = null,
    val license: String? = null,
    val visibility: String? = null,
    @SerialName("visibility_level") val visibilityLevel: String? = null,
    val default_branch: String? = null,
    val star_count: Int = 0,
    val fork_count: Int = 0,
    val watch_count: Int = 0,
    val issue_count: Int = 0,
    val pull_count: Int = 0,
    val branch_count: Int = 0,
    val tag_count: Int = 0,
    val archived: Boolean = false,
    val group: Group? = null,
    val owner: User? = null,
    val created_at: String? = null,
    val updated_at: String? = null,
    val last_activity: String? = null,
    @SerialName("last_updated_at")
    @Serializable(with = CnbNullableTimestampSerializer::class)
    val lastUpdatedAt: String? = null,
    @SerialName("forked_from_repo") val forkedFromRepo: RepoInfo? = null,
) {
    /** CNB 以 visibility_level=Secret 标识加密仓库，旧接口仅返回 visibility 时兼容读取。 */
    val isSecretRepository: Boolean
        get() = (visibilityLevel ?: visibility).equals("Secret", ignoreCase = true)

    /** 优先使用仓库级最新代码更新，不依赖当前选择的分支或默认分支。 */
    val displayUpdatedAt: String?
        get() = sequenceOf(lastUpdatedAt, last_activity, updated_at, created_at)
            .firstOrNull { top.maimaioo.cnbapp.android.utils.parseCnbTimestamp(it) != null }
}

/** Issue、PR 和 fork 来源中的仓库路径摘要。 */
@Serializable
data class RepoInfo(
    val id: String = "",
    val name: String = "",
    val path: String = "",
    val web_url: String? = null,
)

/** Issue */
@Serializable
data class Issue(
    val id: Long = 0,
    val number: String = "0",
    val title: String = "",
    val description: String? = null,
    val body: String? = null,
    val state: String? = null,
    val author: User? = null,
    val assignees: List<User> = emptyList(),
    val labels: List<Label> = emptyList(),
    @SerialName("comment_count") val comments: Int = 0,
    val repo: RepoInfo? = null,
    val created_at: String? = null,
    val updated_at: String? = null,
    val closed_at: String? = null,
    val is_pull: Boolean = false,
    @SerialName("state_reason") val stateReason: String? = null,
    val priority: String? = null,
    @SerialName("started_at") val startedAt: String? = null,
    @SerialName("ended_at") val endedAt: String? = null,
)

/** 跨仓库 Issue 列表按仓库路径和编号区分条目。 */
val Issue.listIdentity: String
    get() = repo?.path?.takeIf(String::isNotBlank)?.let { "$it#$number" } ?: "issue:$id"

/** 标签 */
@Serializable
data class Label(
    val id: String = "",
    val name: String = "",
    val color: String? = null,
    val description: String? = null
)

/** Issue / PR 评论 */
@Serializable
data class Note(
    val id: Long = 0,
    val body: String? = null,
    val author: User? = null,
    val created_at: String? = null,
    val updated_at: String? = null,
    val system: Boolean = false,
    val statuses: Map<String, List<CommentStatusGroup>> = emptyMap(),
)

/** Pull Request */
@Serializable
data class PullRequest(
    val id: Long = 0,
    val number: String = "0",
    val title: String = "",
    val description: String? = null,
    val body: String? = null,
    val state: String? = null,
    val author: User? = null,
    val assignees: List<User> = emptyList(),
    val source_branch: String? = null,
    val target_branch: String? = null,
    val head: PullRef? = null,
    val base: PullRef? = null,
    val mergeable: Boolean? = null,
    val merged: Boolean = false,
    val merged_by: User? = null,
    @SerialName("comment_count") val comments: Int = 0,
    val created_at: String? = null,
    val updated_at: String? = null,
    val repo: RepoInfo? = null,
)

/** 跨仓 PR 的编号和详情均属于目标仓库，不能用 fork 源仓库替代。 */
fun PullRequest.targetRepoPath(fallback: String): String =
    repo?.path?.takeIf(String::isNotBlank)
        ?: base?.repo?.path?.takeIf(String::isNotBlank)
        ?: fallback

/** 提交信息 */
@Serializable
data class Commit(
    @SerialName("sha")
    val id: String = "",
    val short_id: String = "",
    val title: String = "",
    val message: String? = null,
    val author: User? = null,
    val committer: User? = null,
    val authored_date: String? = null,
    val committed_date: String? = null,
    val parent_ids: List<String> = emptyList(),
    val commit: CommitPayload? = null,
) {
    val displayTitle: String
        get() = title.ifBlank {
            message?.lineSequence()?.firstOrNull().orEmpty()
                .ifBlank { commit?.message?.lineSequence()?.firstOrNull().orEmpty() }
        }

    val displayShortId: String
        get() = short_id.ifBlank { id.take(8) }

    val displayAuthor: String
        get() = author?.nickname?.ifBlank { author.username }
            ?.ifBlank { commit?.author?.name.orEmpty() }
            ?: commit?.author?.name.orEmpty()
}

@Serializable
data class CommitPayload(
    val message: String? = null,
    val author: CommitSignature? = null,
    val committer: CommitSignature? = null,
)

@Serializable
data class CommitSignature(
    val name: String? = null,
    val email: String? = null,
    val date: String? = null,
)

@Serializable
data class PullRef(
    val ref: String? = null,
    val repo: RepoInfo? = null,
)

/** 分支 */
@Serializable
data class Branch(
    val name: String = "",
    val protected: Boolean = false,
    val commit: Commit? = null
)

/** Tag */
@Serializable
data class Tag(
    val name: String = "",
    val commit: Commit? = null
)

/** 文件树节点 */
@Serializable
data class ContentItem(
    val name: String = "",
    val path: String = "",
    val type: String = "",
    val size: Long = 0,
    val mode: String? = null,
    val content: String? = null,
    val download_url: String? = null
)

@Serializable
data class ContentResponse(
    val name: String = "",
    val path: String = "",
    val type: String = "",
    val size: Long = 0,
    val content: String? = null,
    val encoding: String? = null,
    val entries: List<ContentItem> = emptyList(),
)

/** 流水线构建信息 */
@Serializable
data class Build(
    val sn: String = "",
    /** 构建标题；CNB 构建历史接口字段为 title。 */
    val title: String? = null,
    val pipeline_name: String = "",
    @SerialName("pipelineName") val pipeline_name_camel: String? = null,
    val status: String = "",
    val creator: User? = null,
    val created_at: String? = null,
    @SerialName("createdAt") val created_at_camel: String? = null,
    @SerialName("createTime") val create_time: String? = null,
    val started_at: String? = null,
    @SerialName("startedAt") val started_at_camel: String? = null,
    val finished_at: String? = null,
    @SerialName("finishedAt") val finished_at_camel: String? = null,
    val duration: Long = 0,
    @SerialName("durationMillis") val duration_millis: Long? = null,
    @SerialName("event") val trigger_type: String? = null,
    @SerialName("sourceRef") val source_ref: String? = null,
    @SerialName("source_ref") val source_ref_snake: String? = null,
    @SerialName("targetRef") val target_ref: String? = null,
    @SerialName("target_ref") val target_ref_snake: String? = null,
    @SerialName("commitTitle") val commit_title: String? = null,
    @SerialName("commit_title") val commit_title_snake: String? = null,
    @SerialName("buildLogUrl") val build_log_url: String? = null,
    @SerialName("build_log_url") val build_log_url_snake: String? = null,
    @SerialName("slug") val repo_path: String? = null,
    @SerialName("repo_path") val repo_path_snake: String? = null,
    @SerialName("groupName") val group_name: String? = null,
    @SerialName("userName") val user_name: String? = null,
    @SerialName("nickName") val nickname: String? = null,
    val pipelines: List<BuildPipeline> = emptyList(),
    @SerialName("pipelinesStatus") val pipeline_statuses: Map<String, BuildPipelineStatus> = emptyMap(),
    val branch: String? = null,
    val commit: Commit? = null,
    val web_url: String? = null
) {
    val displayTitle: String
        get() = title.orEmpty().ifBlank {
            displayPipelineName.ifBlank {
                displayCommitTitle.ifBlank { "构建 $sn" }
            }
        }

    val displayPipelineName: String
        get() = pipeline_name.ifBlank {
            pipeline_name_camel ?: pipeline_statuses.values.firstOrNull()?.name.orEmpty()
        }

    val displayBranch: String?
        get() = source_ref ?: source_ref_snake ?: target_ref ?: target_ref_snake ?: branch

    val displayTime: String?
        get() = create_time
            ?: finished_at
            ?: finished_at_camel
            ?: started_at
            ?: started_at_camel
            ?: created_at
            ?: created_at_camel

    val displayCreatedAt: String?
        get() = create_time ?: created_at ?: created_at_camel

    val displayStartedAt: String?
        get() = started_at ?: started_at_camel

    val displayFinishedAt: String?
        get() = finished_at ?: finished_at_camel

    val displayUrl: String?
        get() = build_log_url ?: build_log_url_snake ?: web_url

    val displayCommitTitle: String
        get() = commit_title ?: commit_title_snake ?: commit?.displayTitle.orEmpty()

    val displayRepoPath: String?
        get() = repo_path ?: repo_path_snake

    val displayDuration: Long
        get() = duration.takeIf { it > 0 } ?: duration_millis.orZero()

    private fun Long?.orZero(): Long = this ?: 0L
}

@Serializable
data class BuildPipeline(
    val id: String = "",
    @SerialName("createTime") val create_time: String? = null,
    val duration: Long = 0,
    val labels: String? = null,
    val status: String? = null,
)

/** 单次构建状态接口返回的流水线状态。 */
@Serializable
data class BuildPipelineStatus(
    val duration: Long = 0,
    val id: String = "",
    val labels: List<BuildPipelineLabel> = emptyList(),
    @SerialName("metricCoreHours") val metric_core_hours: Double = 0.0,
    @SerialName("metricDuration") val metric_duration: Double = 0.0,
    val name: String = "",
    val stages: List<BuildStage> = emptyList(),
    val status: String = "",
)

@Serializable
data class BuildPipelineLabel(
    val key: String = "",
    val value: List<String> = emptyList(),
)

@Serializable
data class BuildStage(
    val duration: Long = 0,
    val id: String = "",
    val name: String = "",
    val status: String = "",
)

/** 单个构建阶段的实际日志内容。 */
@Serializable
data class BuildStageLog(
    val duration: Long = 0,
    val content: List<String> = emptyList(),
    val endTime: Long? = null,
    val error: String = "",
    val status: String = "",
    val name: String = "",
    val startTime: Long? = null,
    val id: String = "",
)

/** /build/status/{sn} 返回的状态与流水线进度，不是完整构建历史对象。 */
@Serializable
data class BuildStatusResponse(
    val npc: BuildNpc? = null,
    @SerialName("pipelinesStatus") val pipelines_status: Map<String, BuildPipelineStatus> = emptyMap(),
    val status: String = "",
)

@Serializable
data class BuildNpc(
    val match: String? = null,
    val name: String? = null,
    val sha: String? = null,
    val slug: String? = null,
    val workMode: Boolean? = null,
)

@Serializable
data class BuildLogsResponse(
    val data: List<Build> = emptyList(),
    val timestamp: Long? = null,
    val total: Int = 0,
)

/** 制品库包 */
@Serializable
data class Package(
    val id: Long = 0,
    val name: String = "",
    val type: String = "",
    val description: String? = null,
    val version: String? = null,
    val download_count: Long = 0,
    val created_at: String? = null,
    val updated_at: String? = null
)

/** 通用分页响应 */
@Serializable
data class Page<T>(
    val items: List<T> = emptyList(),
    val page: Int = 1,
    val page_size: Int = 20,
    val total: Long = 0,
    val has_more: Boolean = false
)
