package top.maimaioo.cnbapp.android.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.ContentItem
import top.maimaioo.cnbapp.android.ui.components.RepositoryFeedback
import top.maimaioo.cnbapp.android.ui.viewmodel.CodeBrowserViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.CodeBrowserViewModelFactory

/** 代码浏览页把版本选择和文件树放在同一个入口，保留各版本的滚动位置。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CodeBrowserScreen(repoPath: String, ref: String, path: String, navController: NavController) {
    val context = LocalContext.current
    val app = context.applicationContext as CNBApplication
    val viewModel: CodeBrowserViewModel = viewModel(factory = CodeBrowserViewModelFactory(app))
    LaunchedEffect(repoPath, ref, path) {
        viewModel.open(repoPath, ref.ifBlank { null }, path.takeIf(String::isNotBlank))
    }
    val state by viewModel.state.collectAsState()
    var showRefs by rememberSaveable(repoPath) { mutableStateOf(false) }
    val scrollStates = rememberSaveableStateHolder()
    val onBack: () -> Unit = { if (!viewModel.navigateBack()) navController.popBackStack() }
    BackHandler(onBack = onBack)

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(state.file?.substringAfterLast('/') ?: "代码", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            } },
        )
    }) { padding ->
        if (state.secret) {
            SecretRepositoryNotice(repoPath, Modifier.fillMaxSize().padding(padding),
                onOpenInBrowser = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(secretRepositoryWebUrl(repoPath)))) },
                onBack = { navController.popBackStack() })
        } else Column(Modifier.fillMaxSize().padding(padding)) {
            Row(modifier = Modifier.fillMaxWidth().testTag("code-ref-selector")
                .clickable(enabled = state.ready && state.canRetry) { showRefs = true }
                .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.AccountTree, contentDescription = "切换分支或标签", tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(state.ref ?: "默认分支", modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.Medium)
                Icon(Icons.Default.ExpandMore, contentDescription = null)
            }
            if (state.directory.isNotBlank()) Text(state.directory, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider()
            Box(Modifier.fillMaxSize()) {
                when {
                    state.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    state.error != null -> Box(Modifier.align(Alignment.Center).padding(24.dp)) {
                        RepositoryFeedback(state.error.orEmpty(), state.canRetry, viewModel::retry)
                    }
                    state.content != null -> scrollStates.SaveableStateProvider("file:$repoPath:${state.ref}:${state.file}") {
                        LazyColumn(modifier = Modifier.fillMaxSize(), state = rememberLazyListState(), contentPadding = PaddingValues(16.dp)) {
                            items(state.content.orEmpty().lines()) { line ->
                                Text(line, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                            }
                        }
                    }
                    state.ready && state.items.isEmpty() -> Text("此目录为空", modifier = Modifier.align(Alignment.Center),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> scrollStates.SaveableStateProvider("directory:$repoPath:${state.ref}:${state.directory}") {
                        LazyColumn(modifier = Modifier.fillMaxSize().testTag("code-directory"), state = rememberLazyListState(),
                            contentPadding = PaddingValues(vertical = 8.dp)) {
                            items(state.items.distinctBy(ContentItem::path).sortedBy { if (it.isDirectory) 0 else 1 }, key = ContentItem::path) { item ->
                                DirectoryItem(item) {
                                    if (item.isDirectory) viewModel.loadDir(item.path) else viewModel.loadFile(item.path)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (showRefs && state.ready && !state.secret) RepositoryRefSheet(viewModel, onDismiss = { showRefs = false })
}

/** 分支和标签按需读取，搜索时继续读取后续页，列表触底后自动加载。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RepositoryRefSheet(viewModel: CodeBrowserViewModel, onDismiss: () -> Unit) {
    val codeState by viewModel.state.collectAsState()
    val branches by viewModel.branches.collectAsState()
    val tags by viewModel.tags.collectAsState()
    var showTags by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    LaunchedEffect(showTags) { viewModel.openRefs(showTags) }
    LaunchedEffect(showTags, query) { listState.scrollToItem(0) }
    val page = if (showTags) tags else branches
    val names = if (showTags) tags.items.map { it.name } else branches.items.map { it.name }
    val filtered = names.filter { it.isNotBlank() && it.contains(query.trim(), ignoreCase = true) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.75f)) {
            Text("选择版本", modifier = Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleLarge)
            TabRow(selectedTabIndex = if (showTags) 1 else 0) {
                Tab(selected = !showTags, onClick = { showTags = false }, text = { Text("分支") })
                Tab(selected = showTags, onClick = { showTags = true }, text = { Text("标签") })
            }
            OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true,
                placeholder = { Text(if (showTags) "搜索标签" else "搜索分支") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("code-ref-search"))
            LazyColumn(state = listState, modifier = Modifier.weight(1f).testTag("code-ref-list")) {
                items(filtered, key = { it }) { name ->
                    ListItem(headlineContent = { Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = if (!showTags && name == codeState.defaultBranch) ({ Text("默认分支") }) else null,
                        trailingContent = if (name == codeState.ref) ({ Icon(Icons.Default.Check, contentDescription = "当前版本") }) else null,
                        modifier = Modifier.clickable(enabled = codeState.canRetry) { viewModel.selectRef(name); onDismiss() })
                }
                if (page.loading) item("loading") {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
                if (page.error != null) item("error") {
                    Box(Modifier.padding(16.dp)) {
                        RepositoryFeedback(page.error.orEmpty(), !page.loading && page.canRetry, { viewModel.retryRefs(showTags) })
                    }
                }
                if (page.loaded && !page.hasMore && !page.loading && page.error == null && filtered.isEmpty()) item("empty") {
                    Text(if (query.isBlank()) "暂无${if (showTags) "标签" else "分支"}" else "没有匹配的${if (showTags) "标签" else "分支"}",
                        modifier = Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (page.hasMore && !page.loading && page.error == null) item("more") {
                    LaunchedEffect(showTags, page.items.size, query) { viewModel.loadMoreRefs(showTags) }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

private val ContentItem.isDirectory: Boolean get() = type == "dir" || type == "tree"

@Composable
private fun DirectoryItem(item: ContentItem, onClick: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(imageVector = if (item.isDirectory) Icons.Default.Folder else Icons.Default.Description,
            contentDescription = null,
            tint = if (item.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(item.name, fontWeight = FontWeight.Medium)
    }
}
