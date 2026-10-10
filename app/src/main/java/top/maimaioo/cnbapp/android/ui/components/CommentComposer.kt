package top.maimaioo.cnbapp.android.ui.components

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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import top.maimaioo.cnbapp.android.ui.mentions.isValidCommentUsername

/** Issue 与 PR 共用的评论输入框，保留输入法组合态并支持光标处的用户和 NPC 提及。 */
@Composable
fun CommentComposer(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    sending: Boolean = false,
    candidates: List<CommentMentionCandidate> = DefaultCommentMentionCandidates,
    candidatesLoading: Boolean = false,
    candidatesError: String? = null,
    onMentionRequested: () -> Unit = {},
    onRefreshCandidates: () -> Unit = {},
    onSearchUser: ((String) -> Unit)? = null,
    userLookupQuery: String? = null,
    userLookupLoading: Boolean = false,
    userLookupError: String? = null,
) {
    val query = commentMentionQuery(value)
    val focusRequester = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var dismissed by remember(value) { mutableStateOf(false) }
    var roleCandidateHandle by remember(value) { mutableStateOf<String?>(null) }
    val roleCandidate = candidates.find { !it.isUser && it.handle == roleCandidateHandle }
    val candidatesScrollState = key(roleCandidateHandle) { rememberScrollState() }
    val matches = remember(query, candidates) {
        if (query == null) emptyList() else candidates.filter { candidate ->
            candidate.handle.contains(query.handle, ignoreCase = true) ||
                candidate.displayName.contains(query.handle, ignoreCase = true) ||
                candidate.roles.any { it.name.contains(query.handle, ignoreCase = true) }
        }
    }
    val showCandidates = focused && enabled && !sending && !dismissed && query != null
    LaunchedEffect(showCandidates) {
        if (showCandidates) onMentionRequested()
    }

    Surface(modifier = modifier, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.navigationBarsPadding().imePadding()) {
            // 候选使用同一窗口内的普通布局，避免 Popup 抢走输入框焦点和输入法连接。
            if (showCandidates) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (roleCandidate != null) {
                            IconButton(onClick = { roleCandidateHandle = null }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回 NPC 列表")
                            }
                        }
                        Text(
                            text = roleCandidate?.displayName ?: "提及用户或 NPC",
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = onRefreshCandidates, enabled = !candidatesLoading) {
                            Icon(Icons.Default.Refresh, contentDescription = "刷新关注的 NPC")
                        }
                        IconButton(onClick = { dismissed = true }) {
                            Icon(Icons.Default.Close, contentDescription = "关闭提及候选")
                        }
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp)
                            .verticalScroll(candidatesScrollState),
                    ) {
                        if (candidatesLoading) {
                            Text("正在同步 NPC…", modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
                        }
                        candidatesError?.let { message ->
                            Text(
                                text = message,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        val candidate = roleCandidate
                        if (candidate != null) {
                            DropdownMenuItem(
                                text = { Text(candidate.defaultRole?.let { "默认角色：$it" } ?: "使用默认角色") },
                                onClick = {
                                    onValueChange(insertCommentMention(value, candidate.handle))
                                    roleCandidateHandle = null
                                    focusRequester.requestFocus()
                                },
                            )
                            candidate.roles.forEach { role ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(role.name)
                                            role.slogan?.takeIf(String::isNotBlank)?.let {
                                                Text(it, style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                    },
                                    onClick = {
                                        onValueChange(
                                            insertCommentMention(
                                                value,
                                                "${candidate.targetHandle}(${role.name})",
                                            ),
                                        )
                                        roleCandidateHandle = null
                                        focusRequester.requestFocus()
                                    },
                                )
                            }
                        } else {
                            if (matches.isEmpty() && !candidatesLoading) {
                                Text(
                                    "暂无匹配，可输入完整用户名查找，或 Star NPC 仓库后刷新",
                                    modifier = Modifier.padding(16.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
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
                                    trailingIcon = {
                                        Text(match.source, style = MaterialTheme.typography.labelSmall)
                                    },
                                    leadingIcon = {
                                        CnbAvatar(
                                            avatarUrl = if (match.isUser || match.avatarUsername != null) {
                                                cnbUserAvatarUrl(match.avatarUsername ?: match.handle)
                                                    ?: match.avatarUrl
                                            } else {
                                                match.avatarUrl
                                            },
                                            identityPath = if (match.isUser) null else match.avatarGroupPath,
                                            displayName = match.displayName,
                                            modifier = Modifier.size(28.dp),
                                            useLogoFallback = !match.isUser,
                                        )
                                    },
                                    onClick = {
                                        if (!match.isUser && match.targetHandle.contains('/')) {
                                            roleCandidateHandle = match.handle
                                        } else {
                                            onValueChange(insertCommentMention(value, match.targetHandle))
                                            focusRequester.requestFocus()
                                        }
                                    },
                                )
                            }
                            val username = query?.handle.orEmpty()
                            if (onSearchUser != null && isValidCommentUsername(username) &&
                                matches.none { it.isUser && it.handle.equals(username, ignoreCase = true) }
                            ) {
                                val searching = userLookupLoading && userLookupQuery == username
                                DropdownMenuItem(
                                    text = { Text(if (searching) "正在查找 @$username…" else "查找用户 @$username") },
                                    enabled = !searching,
                                    onClick = { onSearchUser(username) },
                                )
                            }
                            if (userLookupQuery == username) {
                                userLookupError?.let {
                                    Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodySmall)
                                }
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
                    placeholder = { Text("输入评论，@ 提及用户或 NPC") },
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
