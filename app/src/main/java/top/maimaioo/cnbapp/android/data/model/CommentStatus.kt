package top.maimaioo.cnbapp.android.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** 官方 api.StatusGroup；只读取展示需要的字段，不保存执行凭据或用量上下文。 */
@Serializable
data class CommentStatusGroup(
    val key: Map<String, String> = emptyMap(),
    val statuses: List<CommentStatusItem> = emptyList(),
) {
    val name: String get() = key["name"].orEmpty()
    val slug: String get() = key["slug"].orEmpty()
}

/** pending 只表示尚未结束，接口不能进一步区分排队与正在执行。 */
@Serializable
data class CommentStatusItem(
    val state: String = "",
    val context: String = "",
    val description: String = "",
    @SerialName("target_url") val targetUrl: String? = null,
)

val Note.npcStatuses: List<CommentStatusGroup>
    get() = statuses["npc"].orEmpty()

val Note.hasPendingNpcStatus: Boolean
    get() = npcStatuses.any { group -> group.statuses.any { it.state == "pending" } }

/** 没有独立 ID 的旧评论保留稳定的内容标识。 */
fun Note.commentIdentity(): String = if (id > 0L) "id:$id" else "$created_at:${author?.username}:$body"
