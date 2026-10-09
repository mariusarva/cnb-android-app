package top.maimaioo.cnbapp.android.ui.mentions

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/** NPC 提及候选，handle 会原样写入评论正文。 */
data class CommentMentionCandidate(
    val handle: String,
    val displayName: String = handle,
    val subtitle: String? = null,
    /** 实际写入评论的 NPC 路径；系统 CodeBuddy 需要完整路径才能指定模型。 */
    val targetHandle: String = handle,
    /** 该 NPC 支持的模型；为空表示直接插入 targetHandle。 */
    val models: List<String> = emptyList(),
)

val CodeBuddyModels = listOf(
    "deepseek-v4.1-flash",
    "glm-5.3",
    "glm-5.3-flash",
    "glm-5.3-flashx",
    "kimi-k3",
    "hy4-preview",
)

/** CNB 评论页常用的 NPC 提及入口。 */
val DefaultCommentMentionCandidates = listOf(
    CommentMentionCandidate(
        handle = "CodeBuddy",
        displayName = "CodeBuddy",
        subtitle = "选择模型后以 @npc/CodeBuddy(模型) 呼唤",
        targetHandle = "npc/CodeBuddy",
        models = CodeBuddyModels,
    ),
    CommentMentionCandidate("npc/CodeBuddy", subtitle = "使用默认模型"),
    CommentMentionCandidate("npc/hok"),
    CommentMentionCandidate("npc/image"),
    CommentMentionCandidate("npc/create-npc"),
    CommentMentionCandidate("npc/office"),
)

/** 正在编辑的提及范围，替换时保留其前后的正文。 */
data class CommentMentionQuery(val handle: String, val start: Int, val end: Int)

private val mentionPattern = Regex("(?:^|\\s)@([A-Za-z0-9_./-]*)$")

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
