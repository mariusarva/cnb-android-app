package top.maimaioo.cnbapp.android.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.first
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.CommentAttachmentTarget
import top.maimaioo.cnbapp.android.ui.attachments.insertCommentAttachment
import top.maimaioo.cnbapp.android.ui.viewmodel.CommentAttachmentsViewModel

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import top.maimaioo.cnbapp.android.ui.mentions.CommentMentionCandidate
import top.maimaioo.cnbapp.android.ui.mentions.DefaultCommentMentionCandidates
import top.maimaioo.cnbapp.android.ui.mentions.commentMentionQuery
import top.maimaioo.cnbapp.android.ui.mentions.commentMentionRoleSearch
import top.maimaioo.cnbapp.android.ui.mentions.filterCommentMentionCandidates
import top.maimaioo.cnbapp.android.ui.mentions.filterCommentMentionRoles
import top.maimaioo.cnbapp.android.ui.mentions.insertCommentMention
import top.maimaioo.cnbapp.android.ui.mentions.isValidCommentUsername
import top.maimaioo.cnbapp.android.ui.mentions.isNpcNamespaceMentionQuery
import top.maimaioo.cnbapp.android.ui.mentions.replaceCommentMentionQuery
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton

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
    attachmentTarget: CommentAttachmentTarget? = null,
    workMode: Boolean = false,
    onWorkModeChange: ((Boolean) -> Unit)? = null,
) {
    val attachmentModel = if (attachmentTarget != null) {
        val app = LocalContext.current.applicationContext as CNBApplication
        val generation by app.oauthManager.accountGeneration.collectAsState()
        viewModel<CommentAttachmentsViewModel>(
            key = "attachments:$generation:$attachmentTarget",
            factory = object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    CommentAttachmentsViewModel(app, attachmentTarget) as T
            },
        )
    } else null
    val attachmentItems = attachmentModel?.items?.collectAsState()?.value.orEmpty()
    val currentValue by rememberUpdatedState(value)
    val changeValue by rememberUpdatedState(onValueChange)
    val uploaded = attachmentItems.firstOrNull { it.markdown != null }
    LaunchedEffect(attachmentModel, uploaded?.id) {
        if (attachmentModel != null && uploaded != null) {
            val readyValue = snapshotFlow { currentValue }.first { it.composition == null }
            if (attachmentModel.items.value.any { it.id == uploaded.id }) {
                changeValue(insertCommentAttachment(readyValue, requireNotNull(uploaded.markdown)))
                attachmentModel.remove(uploaded.id)
            }
        }
    }
    val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) {
        attachmentModel?.add(it)
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        attachmentModel?.add(it)
    }
    val query = commentMentionQuery(value)
    val focusRequester = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var dismissed by remember(value) { mutableStateOf(false) }
    var roleCandidateHandle by remember { mutableStateOf<String?>(null) }
    var parentMentionQuery by remember { mutableStateOf("") }
    var previousCandidatesQuery by remember { mutableStateOf<String?>(null) }
    val selectedRoleCandidate = candidates.find { !it.isUser && it.handle == roleCandidateHandle }
    val roleCandidate = selectedRoleCandidate?.takeIf { candidate ->
        value.composition != null || !value.selection.collapsed ||
            (query != null && '(' in query.handle &&
                query.handle.substringBefore('(').equals(candidate.targetHandle, ignoreCase = true))
    }
    val candidatesListState = rememberLazyListState()
    val rolesListState = rememberLazyListState()
    val matches = remember(query, candidates) {
        if (query == null) emptyList() else filterCommentMentionCandidates(candidates, query.handle)
    }
    val matchingRoles = remember(query, roleCandidate) {
        if (query == null || roleCandidate == null) emptyList()
        else filterCommentMentionRoles(roleCandidate, query.handle)
    }
    val showCandidates = focused && enabled && !sending && !dismissed && query != null
    LaunchedEffect(showCandidates) {
        if (showCandidates) onMentionRequested()
    }
    LaunchedEffect(showCandidates, roleCandidateHandle, query?.handle) {
        if (showCandidates) {
            if (roleCandidate != null) {
                rolesListState.scrollToItem(0)
            } else if (previousCandidatesQuery != query?.handle) {
                candidatesListState.scrollToItem(0)
                previousCandidatesQuery = query?.handle
            }
        }
    }
    LaunchedEffect(query, value.composition, value.selection, selectedRoleCandidate) {
        // 输入法组词期间暂时隐藏候选，保持当前角色层级。
        // 删除角色前缀或改为另一个仓库时返回一级，避免插入此前仓库的角色。
        if (value.composition == null && value.selection.collapsed &&
            (query == null || (selectedRoleCandidate != null && roleCandidate == null))
        ) {
            roleCandidateHandle = null
        }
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
                            IconButton(onClick = {
                                roleCandidateHandle = null
                                onValueChange(replaceCommentMentionQuery(value, parentMentionQuery))
                                focusRequester.requestFocus()
                            }) {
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
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp),
                        state = if (roleCandidate != null) rolesListState else candidatesListState,
                    ) {
                        if (candidatesLoading) {
                            item(key = "candidates-loading") {
                                Text("正在同步 NPC…", modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        candidatesError?.let { message ->
                            item(key = "candidates-error") {
                                Text(
                                    text = message,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        val candidate = roleCandidate
                        if (candidate != null) {
                            if (matchingRoles.isEmpty() && !candidatesLoading) {
                                item(key = "no-matching-roles") {
                                    Text(
                                        "暂无匹配角色，可继续修改输入或返回 NPC 列表",
                                        modifier = Modifier.padding(16.dp),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                            items(matchingRoles, key = { "role:${it.name}" }) { role ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(role.name)
                                            role.slogan?.takeIf(String::isNotBlank)?.let {
                                                Text(it, style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                    },
                                    leadingIcon = { CommentMentionAvatar(candidate, role.avatarUrl) },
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
                                item(key = "no-matches") {
                                    Text(
                                        "暂无匹配，可输入完整用户名查找，或 Star NPC 仓库后刷新",
                                        modifier = Modifier.padding(16.dp),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                            items(
                                matches,
                                key = { "${if (it.isUser) "user" else "npc"}:${it.handle}:${it.source}" },
                            ) { match ->
                                MentionCandidateItem(
                                    candidate = match,
                                    onClick = {
                                        if (!match.isUser && match.targetHandle.contains('/')) {
                                            parentMentionQuery = query?.handle.orEmpty()
                                            roleCandidateHandle = match.handle
                                            val rolePrefix = commentMentionRoleSearch(match, query?.handle.orEmpty())
                                            onValueChange(
                                                replaceCommentMentionQuery(
                                                    value,
                                                    "${match.targetHandle}($rolePrefix",
                                                ),
                                            )
                                            focusRequester.requestFocus()
                                        } else {
                                            onValueChange(insertCommentMention(value, match.targetHandle))
                                            focusRequester.requestFocus()
                                        }
                                    },
                                )
                            }
                            val username = query?.handle.orEmpty()
                            val showUserLookup = !isNpcNamespaceMentionQuery(username)
                            if (showUserLookup && onSearchUser != null && isValidCommentUsername(username) &&
                                matches.none { it.isUser && it.handle.equals(username, ignoreCase = true) }
                            ) {
                                val searching = userLookupLoading && userLookupQuery == username
                                item(key = "search-user:$username") {
                                    DropdownMenuItem(
                                        text = { Text(if (searching) "正在查找 @$username…" else "查找用户 @$username") },
                                        enabled = !searching,
                                        onClick = { onSearchUser(username) },
                                    )
                                }
                            }
                            if (showUserLookup && userLookupQuery == username) {
                                userLookupError?.let {
                                    item(key = "user-lookup-error:$username") {
                                        Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error,
                                            style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider()
                }
            }
            if (onWorkModeChange != null) {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .toggleable(
                            value = workMode,
                            enabled = enabled && !sending,
                            role = Role.Switch,
                            onValueChange = onWorkModeChange,
                        )
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("NPC 替我上班", style = MaterialTheme.typography.labelLarge)
                        if (workMode) Text(
                            "允许本条评论中的 NPC 写代码、推送和创建 PR，需仓库开发者权限",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = workMode, onCheckedChange = null, enabled = enabled && !sending)
                }
            }
            if (attachmentModel != null) CommentAttachmentBar(
                attachmentItems, enabled && !sending,
                { pickImages.launch("image/*") }, { pickFiles.launch(arrayOf("*/*")) },
                attachmentModel::retry, attachmentModel::remove,
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier.weight(1f)
                        .focusRequester(focusRequester)
                        .onFocusChanged { focused = it.isFocused },
                    enabled = enabled && !sending,
                    label = "输入评论，@ 提及用户或 NPC",
                    useLabelAsPlaceholder = true,
                    maxLines = 4,
                )
                Spacer(modifier = Modifier.width(8.dp))
                IconButton(
                    onClick = onSend,
                    enabled = enabled && !sending && attachmentItems.isEmpty() && value.text.isNotBlank(),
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

@Composable
private fun MentionCandidateItem(
    candidate: CommentMentionCandidate,
    onClick: () -> Unit,
) {
    val textContent: @Composable () -> Unit = {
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
    }
    val sourceContent: @Composable () -> Unit = {
        Text(candidate.source, style = MaterialTheme.typography.labelSmall)
    }
    if (candidate.isUser || candidate.handle.equals("CodeBuddy", ignoreCase = true)) {
        DropdownMenuItem(
            text = textContent,
            leadingIcon = { CommentMentionAvatar(candidate) },
            trailingIcon = sourceContent,
            onClick = onClick,
        )
    } else {
        DropdownMenuItem(
            text = textContent,
            trailingIcon = sourceContent,
            onClick = onClick,
        )
    }
}

@Composable
private fun CommentMentionAvatar(candidate: CommentMentionCandidate, roleAvatarUrl: String? = null) {
    val username = if (candidate.isUser) candidate.handle else candidate.avatarUsername
    CnbAvatar(
        avatarUrl = normalizeCnbImageUrl(roleAvatarUrl) ?: normalizeCnbImageUrl(candidate.avatarUrl)
            ?: username?.let { cnbUserAvatarUrl(it) },
        identityPath = if (candidate.isUser) null else candidate.avatarGroupPath,
        displayName = candidate.displayName,
        modifier = Modifier.size(28.dp),
        useLogoFallback = !candidate.isUser,
        throttleNetworkRequests = !candidate.isUser,
    )
}
