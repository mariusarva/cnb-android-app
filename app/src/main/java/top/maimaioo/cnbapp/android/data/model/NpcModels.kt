package top.maimaioo.cnbapp.android.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** CNB 评论选择器内置的仓库入口；其余入口来自当前用户的 Star 列表。 */
val DefaultNpcRepositoryPaths = listOf("cnb/feedback", "npc/CodeBuddy", "npc/hok")

/** NPC 收藏列表读取仓库路径与已有的 owner/group 头像信息，不依赖可能为字符串的仓库 ID。 */
@Serializable
data class NpcStarredRepo(
    val path: String = "",
    val description: String? = null,
    val visibility: String? = null,
    @SerialName("visibility_level") val visibilityLevel: String? = null,
    @SerialName("default_branch") val defaultBranch: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("last_activity") val lastActivity: String? = null,
    val owner: User? = null,
    val group: Group? = null,
) {
    val isSecretRepository: Boolean
        get() = (visibilityLevel ?: visibility).equals("Secret", ignoreCase = true)
}

/** 仓库公开配置中的 NPC 角色；name 同时是评论中括号内的调用参数。 */
data class NpcRole(
    val name: String,
    val slogan: String? = null,
    /** 配置中 avatar.src 解析后的地址；不可用时回退到仓库头像。 */
    val avatarUrl: String? = null,
)

data class NpcRepositoryEntry(
    val path: String,
    val description: String? = null,
    val roles: List<NpcRole> = emptyList(),
    val defaultRole: String? = null,
    val defaultBranch: String? = null,
    val repositoryUpdatedAt: String? = null,
    val avatarUrl: String? = null,
    val avatarUsername: String? = null,
    val avatarGroupPath: String? = null,
)

/** 目录与角色逐步到达；部分配置不可读时仍保留仓库默认提及入口。 */
data class NpcCatalogState(
    val entries: List<NpcRepositoryEntry> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
)
