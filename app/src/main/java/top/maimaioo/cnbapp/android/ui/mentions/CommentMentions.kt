package top.maimaioo.cnbapp.android.ui.mentions

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import top.maimaioo.cnbapp.android.data.model.NpcRepositoryEntry
import top.maimaioo.cnbapp.android.data.model.NpcRole
import top.maimaioo.cnbapp.android.data.model.DefaultNpcRepositoryPaths
import top.maimaioo.cnbapp.android.data.model.User
import java.util.Locale

/** 用户或 NPC 提及候选，handle 会原样写入评论正文。 */
data class CommentMentionCandidate(
    val handle: String,
    val displayName: String = handle,
    val subtitle: String? = null,
    /** 角色提及使用所属仓库的完整路径。 */
    val targetHandle: String = handle,
    /** 角色来自仓库配置；CodeBuddy 的角色名对应模型名。 */
    val roles: List<NpcRole> = emptyList(),
    val defaultRole: String? = null,
    val source: String = "关注",
    val isUser: Boolean = false,
    val avatarUrl: String? = null,
    val avatarUsername: String? = null,
    val avatarGroupPath: String? = null,
)

/** 系统 NPC 无需 Star 即可使用，其他候选从账号 Star 列表获取。 */
val DefaultCommentMentionCandidates = listOf(
    CommentMentionCandidate(
        handle = "CodeBuddy",
        subtitle = "系统 NPC",
        source = "默认",
        avatarGroupPath = "npc",
    ),
) + DefaultNpcRepositoryPaths.map {
    CommentMentionCandidate(it, source = "默认", avatarGroupPath = it.substringBeforeLast('/'))
}

/** 保留系统和默认仓库入口，其余候选由当前账号关注的 NPC 仓库补充。 */
fun commentMentionCandidates(entries: List<NpcRepositoryEntry>): List<CommentMentionCandidate> {
    val dynamic = entries.map { entry ->
        val default = DefaultCommentMentionCandidates.find { it.handle.equals(entry.path, ignoreCase = true) }
        CommentMentionCandidate(
            handle = entry.path,
            subtitle = entry.description?.takeIf(String::isNotBlank),
            roles = entry.roles,
            defaultRole = entry.defaultRole,
            source = default?.source ?: "关注",
            avatarUrl = entry.avatarUrl,
            avatarUsername = entry.avatarUsername,
            avatarGroupPath = entry.avatarGroupPath ?: default?.avatarGroupPath,
        )
    }
    val codeBuddyRepository = dynamic.find { it.handle.equals("npc/CodeBuddy", ignoreCase = true) }
    return DefaultCommentMentionCandidates.map { default ->
        dynamic.find { it.handle.equals(default.handle, ignoreCase = true) }
            ?: if (default.handle.equals("CodeBuddy", ignoreCase = true) && codeBuddyRepository != null) {
                default.copy(
                    targetHandle = codeBuddyRepository.targetHandle.takeIf { codeBuddyRepository.roles.isNotEmpty() }
                        ?: default.targetHandle,
                    roles = codeBuddyRepository.roles,
                    defaultRole = codeBuddyRepository.defaultRole,
                    avatarUrl = codeBuddyRepository.avatarUrl,
                    avatarUsername = codeBuddyRepository.avatarUsername,
                    avatarGroupPath = codeBuddyRepository.avatarGroupPath ?: default.avatarGroupPath,
                )
            } else {
                default
            }
    } + dynamic.filterNot { candidate ->
        DefaultCommentMentionCandidates.any { it.handle.equals(candidate.handle, ignoreCase = true) }
    }
}

/** 用户昵称只用于显示与筛选，正文始终使用 CNB username。 */
fun userCommentMentionCandidates(users: List<User>): List<CommentMentionCandidate> = users
    .filter { isValidCommentUsername(it.username) }
    .associateByTo(linkedMapOf()) { it.username.lowercase(Locale.ROOT) }
    .values
    .map { user ->
        val name = user.nickname.ifBlank { user.name }.ifBlank { user.username }
        CommentMentionCandidate(
            handle = user.username,
            displayName = if (name.equals(user.username, ignoreCase = true)) {
                user.username
            } else {
                "$name (${user.username})"
            },
            source = "用户",
            isUser = true,
            avatarUrl = user.avatar,
        )
    }

/** NPC 与同名用户使用相同的 @ 语法时，候选只保留 NPC，避免把 NPC 误选成普通用户。 */
fun combineCommentMentionCandidates(
    users: List<CommentMentionCandidate>,
    npcs: List<CommentMentionCandidate>,
): List<CommentMentionCandidate> {
    val npcHandles = npcs.flatMap { listOf(it.handle, it.targetHandle) }
        .map { it.lowercase(Locale.ROOT) }
        .toSet()
    return users.filterNot { it.handle.lowercase(Locale.ROOT) in npcHandles } + npcs
}

/** 正在编辑的提及范围，替换时保留其前后的正文。 */
data class CommentMentionQuery(val handle: String, val start: Int, val end: Int)

private val mentionPattern = Regex("(?:^|\\s)@([^\\s@()]*)$")

/** 只在完整光标处识别提及；中文组词或选择文字时不展示、改写候选。 */
fun commentMentionQuery(value: TextFieldValue): CommentMentionQuery? {
    if (value.composition != null || !value.selection.collapsed) return null
    val cursor = value.selection.end
    if (cursor < value.text.length && !value.text[cursor].isWhitespace()) return null
    val match = mentionPattern.find(value.text.take(cursor)) ?: return null
    return CommentMentionQuery(
        handle = match.groupValues[1],
        start = match.range.first + match.value.indexOf('@'),
        end = cursor,
    )
}

/** 插入提及并移动光标，保留换行和光标之后的正文。 */
fun insertCommentMention(value: TextFieldValue, handle: String): TextFieldValue {
    val query = commentMentionQuery(value) ?: return value
    val suffix = value.text.substring(query.end)
    val mention = "@$handle"
    val existingWhitespace = suffix.takeWhile(Char::isWhitespace).length
    val separator = if (existingWhitespace > 0) "" else " "
    val text = value.text.take(query.start) + mention + separator + suffix
    return TextFieldValue(
        text = text,
        selection = TextRange(
            query.start + mention.length + if (existingWhitespace > 0) existingWhitespace else separator.length,
        ),
    )
}
