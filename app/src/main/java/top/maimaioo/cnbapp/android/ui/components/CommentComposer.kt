package top.maimaioo.cnbapp.android.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp

/** NPC/用户提及候选。候选的 handle 会原样写入评论正文。 */
data class CommentMentionCandidate(
    val handle: String,
    val displayName: String = handle,
    val subtitle: String? = null,
)

/** CNB 评论页当前支持的常用 NPC 提及入口。 */
val DefaultCommentMentionCandidates = listOf(
    CommentMentionCandidate("CodeBuddy", subtitle = "临时免费，年后再说"),
    CommentMentionCandidate("npc/CodeBuddy"),
    CommentMentionCandidate("npc/hok"),
    CommentMentionCandidate("npc/image"),
    CommentMentionCandidate("npc/create-npc"),
    CommentMentionCandidate("npc/office"),
)

/** 返回评论末尾正在输入的 @ 查询；光标只支持在评论末尾时触发候选。 */
fun commentMentionQuery(text: String): String? {
    val match = Regex("(?:^|\\s)@([A-Za-z0-9_/-]*)$").find(text) ?: return null
    return match.groupValues[1]
}

/** 用选中的提及替换末尾查询，并在后面保留一个空格便于继续输入。 */
fun insertCommentMention(text: String, handle: String): String {
    val match = Regex("(?:^|\\s)@([A-Za-z0-9_/-]*)$").find(text)
        ?: return text
    val start = match.range.first + if (text[match.range.first] == ' ') 1 else 0
    return text.substring(0, start) + "@$handle "
}

/** Issue 与 PR 共用的评论输入框，支持 @ NPC 候选和发送。 */
@Composable
fun CommentComposer(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    sending: Boolean = false,
    candidates: List<CommentMentionCandidate> = DefaultCommentMentionCandidates,
) {
    val query = commentMentionQuery(value)
    var dismissedQuery by remember { mutableStateOf<String?>(null) }
    val matches = remember(query, candidates) {
        if (query == null) {
            emptyList()
        } else {
            candidates.filter { candidate ->
                candidate.handle.startsWith(query, ignoreCase = true) ||
                    candidate.displayName.startsWith(query, ignoreCase = true)
            }
        }
    }
    val updateValue: (String) -> Unit = { updatedValue ->
        if (updatedValue != value) dismissedQuery = null
        onValueChange(updatedValue)
    }

    Surface(modifier = modifier, color = MaterialTheme.colorScheme.surface) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f)) {
                OutlinedTextField(
                    value = value,
                    onValueChange = updateValue,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = enabled && !sending,
                    placeholder = { Text("输入评论，@ 可呼唤 NPC") },
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                    keyboardActions = KeyboardActions(onDone = { if (value.isNotBlank()) onSend() }),
                )

                DropdownMenu(
                    expanded = enabled && !sending && query != dismissedQuery && matches.isNotEmpty(),
                    onDismissRequest = { dismissedQuery = query },
                ) {
                    matches.forEach { candidate ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(candidate.displayName)
                                    candidate.subtitle?.let {
                                        Text(
                                            text = it,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            },
                            onClick = {
                                updateValue(insertCommentMention(value, candidate.handle))
                            },
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            IconButton(
                onClick = onSend,
                enabled = enabled && !sending && value.isNotBlank(),
            ) {
                if (sending) {
                    androidx.compose.material3.CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送评论")
                }
            }
        }
    }
}
