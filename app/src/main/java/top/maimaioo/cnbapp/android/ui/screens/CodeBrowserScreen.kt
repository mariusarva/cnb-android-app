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
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import top.maimaioo.cnbapp.android.data.model.RepositoryFile
import top.maimaioo.cnbapp.android.ui.components.CnbIconTile
import top.maimaioo.cnbapp.android.ui.components.CnbSolidCard
import top.maimaioo.cnbapp.android.ui.components.ContentImage
import top.maimaioo.cnbapp.android.ui.components.RepositoryFeedback
import top.maimaioo.cnbapp.android.ui.components.RepositoryRefSelector
import top.maimaioo.cnbapp.android.ui.components.RepositoryRefSheet
import top.maimaioo.cnbapp.android.ui.viewmodel.CodeBrowserViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.CodeBrowserViewModelFactory
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar

/** 代码浏览页把版本选择和文件树放在同一个入口，保留各版本的滚动位置。 */
@Composable
fun CodeBrowserScreen(repoPath: String, ref: String, path: String, navController: NavController) {
    val context = LocalContext.current
    val app = context.applicationContext as CNBApplication
    val viewModel: CodeBrowserViewModel = viewModel(factory = CodeBrowserViewModelFactory(app))
    LaunchedEffect(repoPath, ref, path) {
        viewModel.open(repoPath, ref.ifBlank { null }, path.takeIf(String::isNotBlank))
    }
    val state by viewModel.state.collectAsState()
    val onBack: () -> Unit = { if (!viewModel.navigateBack()) navController.popBackStack() }
    BackHandler(onBack = onBack)

    Scaffold(topBar = {
        SmallTopAppBar(
            title = state.file?.substringAfterLast('/') ?: "代码",
            navigationIcon = { IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            } },
        )
    }) { padding ->
        CodeBrowserContent(repoPath, viewModel, { navController.popBackStack() }, Modifier.padding(padding))
    }
}

/** 仓库代码标签与提交版本页共用内容，导航和顶栏由各自入口负责。 */
@Composable
internal fun CodeBrowserContent(repoPath: String, viewModel: CodeBrowserViewModel, onExit: () -> Unit,
    modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsState()
    val branches by viewModel.branches.collectAsState()
    val tags by viewModel.tags.collectAsState()
    var showRefs by rememberSaveable(repoPath) { mutableStateOf(false) }
    val scrollStates = rememberSaveableStateHolder()
    if (state.secret) {
        SecretRepositoryNotice(repoPath, modifier.fillMaxSize(),
            onOpenInBrowser = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(secretRepositoryWebUrl(repoPath)))) },
            onBack = onExit)
    } else Column(modifier.fillMaxSize()) {
        RepositoryRefSelector(state.ref, state.ready && state.canRetry, { showRefs = true },
            testTagPrefix = "code-ref", description = "切换分支或标签", loading = state.loading)
        val location = state.file ?: state.directory
        if (location.isNotBlank()) Text(location, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("code-location"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider()
        Box(Modifier.fillMaxSize()) {
            when {
                state.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                state.error != null -> Box(Modifier.align(Alignment.Center).padding(24.dp)) {
                    RepositoryFeedback(state.error.orEmpty(), state.canRetry, viewModel::retry)
                }
                state.preview is RepositoryFile.Image -> ContentImage(
                    (state.preview as RepositoryFile.Image).bytes, state.file.orEmpty(), Modifier.padding(16.dp))
                state.preview is RepositoryFile.Binary -> Text("此二进制文件暂不支持预览",
                    modifier = Modifier.align(Alignment.Center).padding(24.dp))
                state.preview is RepositoryFile.Text -> scrollStates.SaveableStateProvider("file:$repoPath:${state.ref}:${state.file}") {
                    LazyColumn(modifier = Modifier.fillMaxSize(), state = rememberLazyListState(), contentPadding = PaddingValues(16.dp)) {
                        items((state.preview as RepositoryFile.Text).content.lines()) { line ->
                            Text(line, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                        }
                    }
                }
                state.ready && state.items.isEmpty() -> Text("此目录为空", modifier = Modifier.align(Alignment.Center),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> scrollStates.SaveableStateProvider("directory:$repoPath:${state.ref}:${state.directory}") {
                    LazyColumn(modifier = Modifier.fillMaxSize().testTag("code-directory"), state = rememberLazyListState(),
                        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 112.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
    if (showRefs && state.ready && !state.secret) RepositoryRefSheet(
        branches, tags, state.ref, state.defaultBranch, state.canRetry,
        viewModel::openRefs, viewModel::loadMoreRefs, viewModel::retryRefs,
        viewModel::selectRef, { showRefs = false }, testTagPrefix = "code-ref")
}

private val ContentItem.isDirectory: Boolean get() = type == "dir" || type == "tree"

@Composable
private fun DirectoryItem(item: ContentItem, onClick: () -> Unit) {
    CnbSolidCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 14.dp, onClick = onClick) {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            CnbIconTile(icon = if (item.isDirectory) Icons.Default.Folder else Icons.Default.Description,
                size = 34.dp,
                tint = if (item.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Text(item.name, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
