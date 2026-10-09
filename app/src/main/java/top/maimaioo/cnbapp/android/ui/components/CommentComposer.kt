package top.maimaioo.cnbapp.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import top.maimaioo.cnbapp.android.ui.mentions.CommentMentionCandidate
import top.maimaioo.cnbapp.android.ui.mentions.DefaultCommentMentionCandidates
import top.maimaioo.cnbapp.android.ui.mentions.commentMentionQuery
import top.maimaioo.cnbapp.android.ui.mentions.insertCommentMention

/** Issue 与 PR 共用的评论输入框，保留输入法组合态并支持光标处的 NPC 提及。 */
@Composable
fun CommentComposer(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    sending: Boolean = false,
    candidates: List<CommentMentionCandidate> = DefaultCommentMentionCandidates,
) {
    val query = commentMentionQuery(value)
    val focusRequester = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var dismissed by remember(value) { mutableStateOf(false) }
    var modelCandidate by remember(value) { mutableStateOf<CommentMentionCandidate?>(null) }
    val matches = remember(query, candidates) {
        if (query == null) emptyList() else candidates.filter { candidate ->
            candidate.handle.startsWith(query.handle, ignoreCase = true) ||
                candidate.displayName.startsWith(query.handle, ignoreCase = true)
        }
    }

    Surface(modifier = modifier, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.navigationBarsPadding().imePadding()) {
            // 候选使用同一窗口内的普通布局，避免 Popup 抢走输入框焦点和输入法连接。
            if (focused && enabled && !sending && !dismissed && matches.isNotEmpty()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = modelCandidate?.let { "选择 ${it.displayName} 模型" } ?: "呼唤 NPC",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        IconButton(onClick = { dismissed = true }) {
                            Icon(Icons.Default.Close, contentDescription = "关闭 NPC 候选")
                        }
                    }
                    Column(
                        modifier = Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState()),
                    ) {
                        val candidate = modelCandidate
                        if (candidate != null) {
                            DropdownMenuItem(
                                text = { Text("默认模型（@${candidate.handle}）") },
                                onClick = {
                                    onValueChange(insertCommentMention(value, candidate.handle))
                                    modelCandidate = null
                                    focusRequester.requestFocus()
                                },
                            )
                            candidate.models.forEach { model ->
                                DropdownMenuItem(
                                    text = { Text(model) },
                                    onClick = {
                                        onValueChange(
                                            insertCommentMention(
                                                value,
                                                "${candidate.targetHandle}($model)",
                                            ),
                                        )
                                        modelCandidate = null
                                        focusRequester.requestFocus()
                                    },
                                )
                            }
                        } else {
                            matches.forEach { match ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(match.displayName)
                                            match.subtitle?.let {
                                                Text(
                                                    text = it,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    },
                                    onClick = {
                                        if (match.models.isNotEmpty()) {
                                            modelCandidate = match
                                        } else {
                                            onValueChange(insertCommentMention(value, match.targetHandle))
                                            focusRequester.requestFocus()
                                        }
                                    },
                                )
                            }
                        }
                    }
                    HorizontalDivider()
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier.weight(1f)
                        .focusRequester(focusRequester)
                        .onFocusChanged { focused = it.isFocused },
                    enabled = enabled && !sending,
                    placeholder = { Text("输入评论，@ 可呼唤 NPC") },
                    maxLines = 4,
                )
                Spacer(modifier = Modifier.width(8.dp))
                IconButton(
                    onClick = onSend,
                    enabled = enabled && !sending && value.text.isNotBlank(),
                ) {
                    if (sending) {
                        CircularProgressIndicator(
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
}
