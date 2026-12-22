package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.ui.components.CnbIconAction
import top.maimaioo.cnbapp.android.ui.components.CnbPill
import top.maimaioo.cnbapp.android.ui.components.CnbPillButton
import top.maimaioo.cnbapp.android.ui.components.RepoCard
import top.maimaioo.cnbapp.android.ui.components.RepositoryFeedback
import top.maimaioo.cnbapp.android.ui.format.RepositorySort
import top.maimaioo.cnbapp.android.ui.format.RepositoryVisibility
import top.maimaioo.cnbapp.android.ui.format.filterRepositories
import top.maimaioo.cnbapp.android.ui.navigation.Routes
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.MainViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.WorkbenchViewModel
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon

/** 当前账号可见仓库：本地搜索和筛选，显式刷新目录。 */
@Composable
fun ReposScreen(navController: NavController, authViewModel: AuthViewModel, workbench: WorkbenchViewModel) {
    val viewModel: MainViewModel = viewModel()
    val allRepos by viewModel.allRepos.collectAsState()
    val loading by viewModel.reposLoading.collectAsState()
    val error by viewModel.reposError.collectAsState()
    val canRetry by viewModel.reposCanRetry.collectAsState()
    val pinned by workbench.pinned.collectAsState()
    val accountReady by workbench.accountReady.collectAsState()
    val pinnedPaths = remember(pinned) { pinned.mapTo(hashSetOf()) { it.path } }
    var query by rememberSaveable { mutableStateOf("") }
    var visibility by rememberSaveable { mutableStateOf(RepositoryVisibility.ALL) }
    var sort by rememberSaveable { mutableStateOf(RepositorySort.RECENT) }
    var sortMenu by remember { mutableStateOf(false) }
    val repos = remember(allRepos, query, visibility, sort) { filterRepositories(allRepos, query, visibility, sort) }
    val listState = rememberLazyListState()

    Column(modifier = Modifier.fillMaxSize()) {
        TextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            label = "搜索名称、路径或描述",
            useLabelAsPlaceholder = true,
            cornerRadius = 24.dp,
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (query.isNotEmpty()) CnbIconAction(Icons.Default.Clear, "清空搜索", onClick = { query = "" })
                    Icon(Icons.Default.Search, contentDescription = "搜索", modifier = Modifier.padding(end = 12.dp))
                }
            },
            singleLine = true,
        )
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RepositoryVisibility.entries.forEach { filter ->
                CnbPill(
                    text = filter.label,
                    selected = visibility == filter,
                    onClick = { visibility = filter },
                )
            }
        }
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("显示 ${repos.size} / ${allRepos.size} 个仓库", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Box {
                CnbPillButton(text = sort.label, icon = Icons.Default.KeyboardArrowDown, onClick = { sortMenu = true })
                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                    RepositorySort.entries.forEach { order ->
                        DropdownMenuItem(text = { Text(order.label) }, onClick = { sort = order; sortMenu = false })
                    }
                }
            }
            CnbIconAction(Icons.Default.Refresh, "刷新仓库", onClick = { viewModel.refreshRepos() }, enabled = !loading && canRetry)
        }
        if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        LazyColumn(modifier = Modifier.fillMaxSize(), state = listState,
            contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            error?.let { message ->
                item("error") { RepositoryFeedback(message, !loading && canRetry) { viewModel.refreshRepos() } }
            }
            if (repos.isEmpty() && !loading && error == null) {
                item("empty") {
                    Text(if (allRepos.isEmpty()) "当前账号没有可见仓库" else "没有匹配的仓库，请调整搜索或筛选条件",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(repos, key = { "repo:${it.path}" }) { repo ->
                RepoCard(repo, isPinned = repo.path in pinnedPaths, pinEnabled = accountReady,
                    onPinChange = { workbench.setPinned(repo, it) }) {
                    navController.navigate(Routes.repoDetail(repo.path, repo.isSecretRepository))
                }
            }
        }
    }
}
