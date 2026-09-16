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
    val last_activity: String? = null
)

/** Issue */
@Serializable
data class Issue(
    val id: Long = 0,
    val number: Int = 0,
    val title: String = "",
    val description: String? = null,
    val state: String? = null,
    val author: User? = null,
    val assignees: List<User> = emptyList(),
    val labels: List<Label> = emptyList(),
    val comments: Int = 0,
    val created_at: String? = null,
    val updated_at: String? = null,
    val closed_at: String? = null,
    val is_pull: Boolean = false
)

/** 标签 */
@Serializable
data class Label(
    val id: Long = 0,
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
    val system: Boolean = false
)

/** Pull Request */
@Serializable
data class PullRequest(
    val id: Long = 0,
    val number: Int = 0,
    val title: String = "",
    val description: String? = null,
    val state: String? = null,
    val author: User? = null,
    val source_branch: String? = null,
    val target_branch: String? = null,
    val mergeable: Boolean? = null,
    val merged: Boolean = false,
    val merged_by: User? = null,
    val additions: Int = 0,
    val deletions: Int = 0,
    val changed_files: Int = 0,
    val commits: Int = 0,
    val comments: Int = 0,
    val created_at: String? = null,
    val updated_at: String? = null
)

/** 提交信息 */
@Serializable
data class Commit(
    val id: String = "",
    val short_id: String = "",
    val title: String = "",
    val message: String? = null,
    val author: User? = null,
    val committer: User? = null,
    val authored_date: String? = null,
    val committed_date: String? = null,
    val parent_ids: List<String> = emptyList()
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

/** 流水线构建信息 */
@Serializable
data class Build(
    val sn: String = "",
    val pipeline_name: String = "",
    val status: String = "",
    val creator: User? = null,
    val created_at: String? = null,
    val started_at: String? = null,
    val finished_at: String? = null,
    val duration: Long = 0,
    val trigger_type: String? = null,
    val branch: String? = null,
    val commit: Commit? = null,
    val web_url: String? = null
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
