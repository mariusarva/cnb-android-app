package top.maimaioo.cnbapp.android.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.maimaioo.cnbapp.android.data.model.Branch
import top.maimaioo.cnbapp.android.data.model.Tag
import top.maimaioo.cnbapp.android.ui.viewmodel.RepositoryPageState
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.TextField

/** 提交列表与代码页共用的分支入口；当前版本始终可见。 */
@Composable
fun RepositoryRefSelector(ref: String?, enabled: Boolean, onClick: () -> Unit,
    testTagPrefix: String, description: String = "切换分支", loading: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth().testTag("$testTagPrefix-selector")
        .clickable(enabled = enabled, onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.AccountTree, contentDescription = description, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Text(ref?.takeIf(String::isNotBlank) ?: if (loading) "读取分支…" else "选择分支",
            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.Medium)
        Icon(Icons.Default.ExpandMore, contentDescription = null)
    }
}

/** 可搜索、按需分页的分支面板；传入标签状态时同时提供标签选择。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepositoryRefSheet(branches: RepositoryPageState<Branch>, tags: RepositoryPageState<Tag>? = null,
    currentRef: String?, defaultBranch: String?, selectionEnabled: Boolean,
    onOpen: (showTags: Boolean) -> Unit, onMore: (showTags: Boolean) -> Unit,
    onRetry: (showTags: Boolean) -> Unit, onSelect: (String) -> Unit, onDismiss: () -> Unit,
    testTagPrefix: String) {
    var showTags by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val selectingTags = showTags && tags != null
    LaunchedEffect(selectingTags) { onOpen(selectingTags) }
    LaunchedEffect(selectingTags, query) { listState.scrollToItem(0) }
    val page = if (selectingTags) requireNotNull(tags) else branches
    val names = if (selectingTags) requireNotNull(tags).items.map { it.name } else branches.items.map { it.name }
    val filtered = names.filter { it.isNotBlank() && it.contains(query.trim(), ignoreCase = true) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.75f)) {
            Text(if (tags == null) "选择分支" else "选择版本", modifier = Modifier.padding(horizontal = 24.dp),
                style = MaterialTheme.typography.titleLarge)
            if (tags != null) TabRow(selectedTabIndex = if (selectingTags) 1 else 0) {
                Tab(selected = !selectingTags, onClick = { showTags = false }, text = { Text("分支") })
                Tab(selected = selectingTags, onClick = { showTags = true }, text = { Text("标签") })
            }
            TextField(value = query, onValueChange = { query = it }, singleLine = true,
                label = if (selectingTags) "搜索标签" else "搜索分支", useLabelAsPlaceholder = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("$testTagPrefix-search"))
            LazyColumn(state = listState, modifier = Modifier.weight(1f).testTag("$testTagPrefix-list")) {
                items(filtered, key = { it }) { name ->
                    ListItem(headlineContent = { Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = if (!selectingTags && name == defaultBranch) ({ Text("默认分支") }) else null,
                        trailingContent = if (name == currentRef) ({ Icon(Icons.Default.Check, contentDescription = "当前版本") }) else null,
                        modifier = Modifier.clickable(enabled = selectionEnabled) { onSelect(name); onDismiss() })
                }
                if (page.loading) item("loading") {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
                if (page.error != null) item("error") {
                    Box(Modifier.padding(16.dp)) {
                        RepositoryFeedback(page.error.orEmpty(), !page.loading && page.canRetry, { onRetry(selectingTags) })
                    }
                }
                if (page.loaded && !page.hasMore && !page.loading && page.error == null && filtered.isEmpty()) item("empty") {
                    Text(if (query.isBlank()) "暂无${if (selectingTags) "标签" else "分支"}" else "没有匹配的${if (selectingTags) "标签" else "分支"}",
                        modifier = Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (page.hasMore && !page.loading && page.error == null) item("more") {
                    LaunchedEffect(selectingTags, page.items.size, query) { onMore(selectingTags) }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}
