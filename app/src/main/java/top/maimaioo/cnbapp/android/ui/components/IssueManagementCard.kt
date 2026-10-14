package top.maimaioo.cnbapp.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import top.maimaioo.cnbapp.android.data.model.Issue
import top.maimaioo.cnbapp.android.data.model.Label
import top.maimaioo.cnbapp.android.data.model.User
import top.maimaioo.cnbapp.android.utils.formatIssueDate
import top.maimaioo.cnbapp.android.utils.ISSUE_PRIORITIES
import top.maimaioo.cnbapp.android.utils.MAX_ISSUE_ASSIGNEES
import top.maimaioo.cnbapp.android.utils.MAX_ISSUE_LABELS
import top.maimaioo.cnbapp.android.utils.IssueManagementAvailability
import top.maimaioo.cnbapp.android.ui.mentions.isValidCommentUsername

private enum class IssueManagementDialog { STATE, ASSIGNEES, LABELS, PRIORITY, DATES }

/** Issue 属性展示；管理开放后启用编辑，写入成功才关闭对话框，失败保留草稿。 */
@Composable
fun IssueManagementCard(
    issue: Issue,
    enabled: Boolean,
    saving: Boolean,
    labels: List<Label>,
    labelsLoading: Boolean,
    labelsError: String?,
    users: List<User>,
    userLookupLoading: Boolean,
    userLookupError: String?,
    operationError: String?,
    onEditRequested: () -> Unit,
    onSearchUser: (String) -> Unit,
    onLoadLabels: () -> Unit,
    onSetState: (String, String, () -> Unit) -> Unit,
    onSetAssignees: (List<String>, () -> Unit) -> Unit,
    onSetLabels: (List<String>, () -> Unit) -> Unit,
    onSetPriority: (String, () -> Unit) -> Unit,
    onSetDates: (String?, String?, () -> Unit) -> Unit,
) {
    var dialog by remember(issue.id, issue.number) { mutableStateOf<IssueManagementDialog?>(null) }
    val editingEnabled = enabled && IssueManagementAvailability.isEnabled
    fun openEditor(selected: IssueManagementDialog) {
        if (!editingEnabled) return
        onEditRequested()
        dialog = selected
    }
    val closed = issue.state.equals("closed", ignoreCase = true)
    val stateLabel = if (closed) {
        when (issue.stateReason) {
            "completed" -> "已关闭 · 已完成"
            "not_planned" -> "已关闭 · 未计划"
            else -> "已关闭"
        }
    } else {
        "开启"
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            IssuePropertyRow("状态", stateLabel, editingEnabled, "修改状态") {
                openEditor(IssueManagementDialog.STATE)
            }
            HorizontalDivider()
            IssuePropertyRow(
                "处理人", issue.assignees.joinToString { "@${it.username}" }.ifBlank { "暂未指定" },
                editingEnabled, "编辑处理人",
            ) { openEditor(IssueManagementDialog.ASSIGNEES) }
            HorizontalDivider()
            IssuePropertyRow(
                "标签", issue.labels.joinToString { it.name }.ifBlank { "暂未指定" }, editingEnabled, "编辑标签",
            ) { openEditor(IssueManagementDialog.LABELS) }
            HorizontalDivider()
            IssuePropertyRow("优先级", issue.priority?.takeIf(String::isNotBlank) ?: "暂未指定", editingEnabled, "编辑优先级") {
                openEditor(IssueManagementDialog.PRIORITY)
            }
            HorizontalDivider()
            val dates = "${formatIssueDate(issue.startedAt) ?: "未设置"} 至 ${formatIssueDate(issue.endedAt) ?: "未设置"}"
            IssuePropertyRow("起止日期", dates, editingEnabled, "编辑起止日期") { openEditor(IssueManagementDialog.DATES) }
            if (!IssueManagementAvailability.isEnabled) {
                Text(
                    IssueManagementAvailability.readOnlyMessage,
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (IssueManagementAvailability.isEnabled && dialog == null) operationError?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    val dismiss = { dialog = null }
    when (if (IssueManagementAvailability.isEnabled) dialog else null) {
        IssueManagementDialog.STATE -> IssueStateDialog(closed, enabled, saving, operationError, dismiss, onSetState)
        IssueManagementDialog.ASSIGNEES -> IssueAssigneesDialog(
            issue.assignees, users, enabled, saving, userLookupLoading, userLookupError, operationError,
            onSearchUser, dismiss, onSetAssignees,
        )
        IssueManagementDialog.LABELS -> IssueLabelsDialog(
            issue.labels, labels, enabled, saving, labelsLoading, labelsError, operationError,
            onLoadLabels, dismiss, onSetLabels,
        )
        IssueManagementDialog.PRIORITY -> IssuePriorityDialog(issue.priority, enabled, saving, operationError, dismiss, onSetPriority)
        IssueManagementDialog.DATES -> IssueDatesDialog(
            issue.startedAt, issue.endedAt, enabled, saving, operationError, dismiss, onSetDates,
        )
        null -> Unit
    }
}

@Composable
private fun IssuePropertyRow(
    title: String,
    value: String,
    enabled: Boolean,
    editDescription: String,
    onEdit: () -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onEdit, enabled = enabled) {
            Icon(Icons.Default.Edit, contentDescription = editDescription, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun IssueEditorDialog(
    title: String,
    enabled: Boolean,
    saving: Boolean,
    canSave: Boolean,
    operationError: String?,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    saveLabel: String = "保存",
    content: @Composable ColumnScope.() -> Unit,
) {
    val maxHeight = LocalConfiguration.current.screenHeightDp.dp * 0.85f
    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(dismissOnBackPress = !saving, dismissOnClickOutside = !saving),
    ) {
        Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp) {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight).padding(20.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(16.dp))
                Column(
                    modifier = Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = content,
                )
                operationError?.let {
                    Text(it, modifier = Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
                Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss, enabled = !saving) { Text("取消") }
                    Button(onClick = onSave, enabled = enabled && !saving && canSave) {
                        if (saving) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(saveLabel)
                    }
                }
            }
        }
    }
}

@Composable
private fun IssueStateDialog(
    closed: Boolean,
    enabled: Boolean,
    saving: Boolean,
    operationError: String?,
    onDismiss: () -> Unit,
    onSetState: (String, String, () -> Unit) -> Unit,
) {
    var reason by remember { mutableStateOf("completed") }
    IssueEditorDialog(
        title = if (closed) "重新打开 Issue" else "关闭 Issue",
        enabled = enabled, saving = saving, canSave = true, operationError = operationError, onDismiss = onDismiss,
        saveLabel = if (closed) "重新打开" else "关闭",
        onSave = { onSetState(if (closed) "open" else "closed", if (closed) "reopened" else reason, onDismiss) },
    ) {
        if (closed) {
            Text("确认重新打开此 Issue？")
        } else {
            Text("选择关闭原因")
            IssueRadioRow("已完成", reason == "completed", !saving) { reason = "completed" }
            IssueRadioRow("未计划", reason == "not_planned", !saving) { reason = "not_planned" }
        }
    }
}

@Composable
private fun IssueAssigneesDialog(
    current: List<User>,
    users: List<User>,
    enabled: Boolean,
    saving: Boolean,
    lookupLoading: Boolean,
    lookupError: String?,
    operationError: String?,
    onSearchUser: (String) -> Unit,
    onDismiss: () -> Unit,
    onSetAssignees: (List<String>, () -> Unit) -> Unit,
) {
    val original = remember { current.map { it.username }.filter(String::isNotBlank).distinctBy { it.lowercase(Locale.ROOT) } }
    var selected by remember { mutableStateOf(original) }
    var query by remember { mutableStateOf("") }
    val username = query.trim().removePrefix("@")
    val candidates = (current + users + selected.map { User(username = it) })
        .filter { isValidCommentUsername(it.username) }.distinctBy { it.username.lowercase(Locale.ROOT) }
        .filter {
            username.isBlank() || it.username.contains(username, ignoreCase = true) ||
                it.nickname.contains(username, ignoreCase = true) || it.name.contains(username, ignoreCase = true) ||
                selected.any { name -> name.equals(it.username, ignoreCase = true) }
        }
        .sortedWith(compareByDescending<User> { selected.any { name -> name.equals(it.username, ignoreCase = true) } }
            .thenBy { it.username.lowercase(Locale.ROOT) })
    IssueEditorDialog(
        "设置处理人", enabled, saving, selected.size <= MAX_ISSUE_ASSIGNEES && normalizedNames(selected) != normalizedNames(original),
        operationError, onDismiss, { onSetAssignees(selected, onDismiss) },
    ) {
        Text("可选择最多 $MAX_ISSUE_ASSIGNEES 位处理人，留空可移除所有处理人。", style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(
            value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(),
            enabled = !saving, singleLine = true, label = { Text("筛选或输入精确用户名") },
        )
        OutlinedButton(onClick = { onSearchUser(username) }, enabled = enabled && !saving && !lookupLoading && isValidCommentUsername(username)) {
            Text(if (lookupLoading) "正在查找…" else "查找用户")
        }
        lookupError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Text("已选择 ${selected.size}/$MAX_ISSUE_ASSIGNEES", style = MaterialTheme.typography.labelMedium)
        if (candidates.isEmpty()) Text("暂无匹配用户，可输入精确用户名查找。", style = MaterialTheme.typography.bodySmall)
        LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
            items(candidates, key = { it.username.lowercase(Locale.ROOT) }) { user ->
                val checked = selected.any { it.equals(user.username, ignoreCase = true) }
                val canSelect = !saving && (checked || selected.size < MAX_ISSUE_ASSIGNEES)
                IssueCheckboxRow(checked, canSelect, onToggle = {
                    selected = if (checked) selected.filterNot { it.equals(user.username, ignoreCase = true) } else selected + user.username
                }) {
                    CnbAvatar(
                        avatarUrl = normalizeCnbImageUrl(user.avatar) ?: cnbUserAvatarUrl(user.username),
                        identityPath = null, displayName = user.nickname.ifBlank { user.username },
                        modifier = Modifier.size(28.dp), useLogoFallback = false,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(user.nickname.ifBlank { user.name }.ifBlank { user.username }, style = MaterialTheme.typography.bodyMedium)
                        Text("@${user.username}", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun IssueLabelsDialog(
    current: List<Label>,
    labels: List<Label>,
    enabled: Boolean,
    saving: Boolean,
    loading: Boolean,
    labelsError: String?,
    operationError: String?,
    onLoadLabels: () -> Unit,
    onDismiss: () -> Unit,
    onSetLabels: (List<String>, () -> Unit) -> Unit,
) {
    val original = remember { current.map { it.name }.filter(String::isNotBlank).distinct() }
    var selected by remember { mutableStateOf(original) }
    val options = (current + labels + selected.map { Label(name = it) })
        .filter { it.name.isNotBlank() }.distinctBy { it.name }.sortedBy { it.name }
    LaunchedEffect(Unit) { onLoadLabels() }
    IssueEditorDialog(
        "设置标签", enabled, saving, !loading && selected.size <= MAX_ISSUE_LABELS && selected.toSet() != original.toSet(),
        operationError, onDismiss, { onSetLabels(selected, onDismiss) },
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("已选择 ${selected.size}/$MAX_ISSUE_LABELS", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            TextButton(onClick = { selected = emptyList() }, enabled = !saving && selected.isNotEmpty()) { Text("清空") }
        }
        if (loading) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text("加载仓库标签…", style = MaterialTheme.typography.bodySmall)
            }
        }
        labelsError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onLoadLabels, enabled = enabled && !saving && !loading) { Text("重试") }
        }
        if (options.isEmpty() && !loading && labelsError == null) Text("仓库暂无标签", style = MaterialTheme.typography.bodySmall)
        options.forEach { label ->
            val checked = label.name in selected
            IssueCheckboxRow(checked, !saving && (checked || selected.size < MAX_ISSUE_LABELS), onToggle = {
                selected = if (checked) selected - label.name else selected + label.name
            }) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(label.name, style = MaterialTheme.typography.bodyMedium)
                    label.description?.takeIf(String::isNotBlank)?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun IssuePriorityDialog(
    priority: String?,
    enabled: Boolean,
    saving: Boolean,
    operationError: String?,
    onDismiss: () -> Unit,
    onSetPriority: (String, () -> Unit) -> Unit,
) {
    var selected by remember { mutableStateOf(priority) }
    IssueEditorDialog(
        "设置优先级", enabled, saving, selected in ISSUE_PRIORITIES && selected != priority,
        operationError, onDismiss, { selected?.let { onSetPriority(it, onDismiss) } },
    ) {
        ISSUE_PRIORITIES.forEach { value ->
            IssueRadioRow(value, selected == value, !saving) { selected = value }
        }
    }
}

@Composable
private fun IssueDatesDialog(
    startedAt: String?,
    endedAt: String?,
    enabled: Boolean,
    saving: Boolean,
    operationError: String?,
    onDismiss: () -> Unit,
    onSetDates: (String?, String?, () -> Unit) -> Unit,
) {
    val originalStart = remember { formatIssueDate(startedAt) }
    val originalEnd = remember { formatIssueDate(endedAt) }
    var start by remember { mutableStateOf(originalStart) }
    var end by remember { mutableStateOf(originalEnd) }
    var editingStart by remember { mutableStateOf<Boolean?>(null) }
    val validRange = start == null || end == null || requireNotNull(start) <= requireNotNull(end)
    val newStart = start?.takeIf { it != originalStart }
    val newEnd = end?.takeIf { it != originalEnd }
    IssueEditorDialog(
        "设置起止日期", enabled, saving, validRange && (newStart != null || newEnd != null),
        operationError, onDismiss, { onSetDates(newStart, newEnd, onDismiss) },
    ) {
        Text("起止日期", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = { editingStart = true }, modifier = Modifier.fillMaxWidth(), enabled = !saving) {
            Text("开始日期：${start ?: "未设置"}")
        }
        OutlinedButton(onClick = { editingStart = false }, modifier = Modifier.fillMaxWidth(), enabled = !saving) {
            Text("截止日期：${end ?: "未设置"}")
        }
        if (!validRange) Text("开始日期不能晚于截止日期", color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall)
    }
    editingStart?.let { choosingStart ->
        IssueDatePicker(
            date = if (choosingStart) start else end,
            title = if (choosingStart) "开始日期" else "截止日期",
            enabled = !saving,
            onDismiss = { editingStart = null },
            onSelected = { selected ->
                if (choosingStart) start = selected else end = selected
                editingStart = null
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IssueDatePicker(
    date: String?,
    title: String,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onSelected: (String) -> Unit,
) {
    val formatter = remember {
        SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
            isLenient = false
            timeZone = TimeZone.getTimeZone("UTC")
        }
    }
    val compact = LocalConfiguration.current.screenWidthDp < 400
    val state = rememberDatePickerState(
        initialSelectedDateMillis = date?.let { formatter.parse(it)?.time },
        yearRange = 1..9999,
        initialDisplayMode = if (compact) DisplayMode.Input else DisplayMode.Picker,
    )
    if (compact) {
        // Material3 DatePickerDialog 固定 360dp 宽；窄屏改用可收缩的容器与日期输入模式。
        IssueEditorDialog(
            title = title, enabled = enabled, saving = !enabled, canSave = state.selectedDateMillis != null,
            operationError = null, onDismiss = onDismiss, saveLabel = "确定",
            onSave = { state.selectedDateMillis?.let { onSelected(formatter.format(Date(it))) } },
        ) {
            DatePicker(state = state, title = null, headline = null, showModeToggle = false)
        }
        return
    }
    DatePickerDialog(
        onDismissRequest = { if (enabled) onDismiss() },
        properties = DialogProperties(dismissOnBackPress = enabled, dismissOnClickOutside = enabled),
        confirmButton = {
            TextButton(enabled = enabled && state.selectedDateMillis != null, onClick = {
                state.selectedDateMillis?.let { onSelected(formatter.format(Date(it))) }
            }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = enabled) { Text("取消") } },
    ) {
        DatePicker(state = state,
            title = { Text(title, modifier = Modifier.padding(start = 24.dp, top = 16.dp)) })
    }
}

@Composable
private fun IssueRadioRow(label: String, selected: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().selectable(selected = selected, enabled = enabled,
        role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Text(label, modifier = Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun IssueCheckboxRow(
    checked: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth().toggleable(value = checked, enabled = enabled,
        role = Role.Checkbox, onValueChange = { onToggle() }).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        content()
    }
}

private fun normalizedNames(names: List<String>): Set<String> = names.map { it.lowercase(Locale.ROOT) }.toSet()
