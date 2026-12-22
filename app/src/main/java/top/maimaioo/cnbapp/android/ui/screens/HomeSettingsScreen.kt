package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.data.local.HomeLayout
import top.maimaioo.cnbapp.android.data.model.Group
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.ui.components.CnbAvatar
import top.maimaioo.cnbapp.android.ui.components.CnbIconTile
import top.maimaioo.cnbapp.android.ui.components.CnbSectionHeader
import top.maimaioo.cnbapp.android.ui.components.RepoCard
import top.maimaioo.cnbapp.android.ui.components.RepositoryFeedback
import top.maimaioo.cnbapp.android.ui.components.RepositoryPinButton
import top.maimaioo.cnbapp.android.ui.components.SortableProjectList
import top.maimaioo.cnbapp.android.ui.navigation.Routes
import top.maimaioo.cnbapp.android.ui.viewmodel.WorkbenchCatalogViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.WorkbenchViewModel
import top.maimaioo.cnbapp.android.ui.components.CnbSolidCard
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.RadioButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeSettingsPage(title: String, navController: NavController,
    actions: @Composable RowScope.() -> Unit = {}, content: @Composable (Modifier) -> Unit) {
    Scaffold(topBar = { TopAppBar(title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = { IconButton(onClick = { navController.popBackStack() }) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
        } }, actions = actions) }) { padding -> content(Modifier.fillMaxSize().padding(padding)) }
}

@Composable
private fun SettingHeadline(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
}

@Composable
private fun SettingSupport(text: String) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun HomeSettingsScreen(navController: NavController, workbench: WorkbenchViewModel) {
    val layout by workbench.layout.collectAsState()
    val pinned by workbench.pinned.collectAsState()
    val sync by workbench.syncStatus.collectAsState()
    HomeSettingsPage("设置", navController) { modifier ->
        Column(modifier.verticalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
            CnbSectionHeader("首页")
            CnbSolidCard(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                cornerRadius = 16.dp,
                contentPadding = PaddingValues(vertical = 4.dp),
            ) {
                ListItem(headlineContent = { SettingHeadline("首页布局") },
                    leadingContent = { CnbIconTile(Icons.Default.ViewAgenda, size = 30.dp) },
                    trailingContent = { Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(layout.label, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Icon(Icons.Default.ChevronRight, contentDescription = null)
                    } }, modifier = Modifier.clickable { navController.navigate(Routes.HOME_LAYOUT) })
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(horizontal = 16.dp))
                ListItem(headlineContent = { SettingHeadline("首页常用项目") },
                    supportingContent = { SettingSupport("选择项目与调整顺序") },
                    leadingContent = { CnbIconTile(Icons.Default.PushPin, size = 30.dp) },
                    trailingContent = { Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${pinned.size} 个", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Icon(Icons.Default.ChevronRight, contentDescription = null)
                    } }, modifier = Modifier.clickable { navController.navigate(Routes.HOME_PROJECTS) })
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(horizontal = 16.dp))
                ListItem(headlineContent = { SettingHeadline("多设备同步") },
                    supportingContent = { SettingSupport(sync.phase.label) },
                    leadingContent = { CnbIconTile(Icons.Default.Sync, size = 30.dp) },
                    trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                    modifier = Modifier.clickable { navController.navigate(Routes.HOME_SYNC) })
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(horizontal = 16.dp))
                ListItem(headlineContent = { SettingHeadline("界面与主题") },
                    supportingContent = { SettingSupport("主题模式、种子色") },
                    leadingContent = { CnbIconTile(Icons.Default.Palette, size = 30.dp) },
                    trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                    modifier = Modifier.clickable { navController.navigate(Routes.INTERFACE_SETTINGS) })
            }
            CnbSectionHeader("应用")
            CnbSolidCard(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                cornerRadius = 16.dp,
                contentPadding = PaddingValues(vertical = 4.dp),
            ) {
                ListItem(headlineContent = { SettingHeadline("应用更新") },
                    supportingContent = { SettingSupport("检查 Release 或 Alpha 更新") },
                    leadingContent = { CnbIconTile(Icons.Default.SystemUpdate, size = 30.dp) },
                    trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                    modifier = Modifier.clickable { navController.navigate(Routes.UPDATE) })
                if (AppDiagnostics.enabled) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(horizontal = 16.dp))
                    ListItem(headlineContent = { SettingHeadline("诊断日志") },
                        supportingContent = { SettingSupport("查看、筛选并导出日志") },
                        leadingContent = { CnbIconTile(Icons.Default.BugReport, size = 30.dp) },
                        trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
                        modifier = Modifier.clickable { navController.navigate(Routes.DIAGNOSTICS) })
                }
            }
        }
    }
}

@Composable
fun HomeLayoutScreen(navController: NavController, workbench: WorkbenchViewModel) {
    val selectedLayout by workbench.layout.collectAsState()
    HomeSettingsPage("首页布局", navController) { modifier ->
        Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HomeLayout.entries.forEach { layout ->
                CnbSolidCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 16.dp,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    Row(Modifier.fillMaxWidth().clickable { workbench.setLayout(layout) }.padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        RadioButton(selected = selectedLayout == layout, onClick = { workbench.setLayout(layout) })
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(layout.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(if (layout == HomeLayout.CARDS) "项目状态分行展示" else "一屏容纳更多项目",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        HomeLayoutPreview(layout)
                    }
                }
            }
        }
    }
}

@Composable
fun HomeSyncScreen(navController: NavController, workbench: WorkbenchViewModel) {
    val sync by workbench.syncStatus.collectAsState()
    HomeSettingsPage("多设备同步", navController) { modifier ->
        Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CnbSolidCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 16.dp,
                contentPadding = PaddingValues(14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(sync.phase.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(sync.detail, style = MaterialTheme.typography.bodySmall)
                    Text("同一账号自动同步常用项目、钉住状态、排列顺序和首页布局。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    sync.lastSuccessMillis?.let { time ->
                        Text("最后成功：${java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(time))}",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Button(onClick = workbench::retrySync,
                        enabled = sync.phase != top.maimaioo.cnbapp.android.repository.HomeSyncPhase.SYNCING,
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        cornerRadius = 16.dp) {
                        Text(if (sync.phase == top.maimaioo.cnbapp.android.repository.HomeSyncPhase.SYNCED) "立即同步" else "重试同步",
                            style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeLayoutPreview(layout: HomeLayout) {
    val line = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(10.dp)) {
        Column(Modifier.width(56.dp).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (layout == HomeLayout.CARDS) {
                repeat(2) {
                    Surface(Modifier.fillMaxWidth().height(18.dp),
                        shape = MaterialTheme.shapes.extraSmall,
                        color = MaterialTheme.colorScheme.surface) {
                        Column(Modifier.fillMaxSize().padding(horizontal = 5.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            repeat(2) {
                                Box(Modifier.fillMaxWidth().height(3.dp).background(line, MaterialTheme.shapes.extraSmall))
                            }
                        }
                    }
                }
            } else {
                repeat(4) {
                    Box(Modifier.fillMaxWidth().height(5.dp).background(line, MaterialTheme.shapes.extraSmall))
                }
            }
        }
    }
}

@Composable
fun HomeProjectsScreen(navController: NavController, workbench: WorkbenchViewModel, catalog: WorkbenchCatalogViewModel) {
    val pinned by workbench.pinned.collectAsState()
    val available by catalog.repos.collectAsState()
    val accountReady by workbench.accountReady.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(catalog) { catalog.loadRepos() }
    val pinnedPaths = pinned.mapTo(hashSetOf()) { it.path }
    val candidates = available.items.filter { it.path !in pinnedPaths &&
        (query.isBlank() || it.name.contains(query, true) || it.path.contains(query, true)) }
    HomeSettingsPage("首页常用项目", navController,
        actions = { IconButton(onClick = { catalog.loadRepos(true) }, enabled = !available.loading) {
            Icon(Icons.Default.Refresh, contentDescription = "刷新可选仓库")
        } }) { modifier ->
        SortableProjectList(repos = pinned, title = "已钉住 ${pinned.size} 个项目", onOrder = workbench::reorder, modifier = modifier,
            onDraggingChanged = workbench::setSorting,
            after = {
                if (pinned.isEmpty()) item("no-pins") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                        Text("暂无钉住的仓库", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item("available-heading") { CnbSectionHeader("可选仓库", modifier = Modifier.padding(top = 8.dp)) }
                item("search") {
                    TextField(value = query, onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = "搜索仓库", useLabelAsPlaceholder = true,
                        insideMargin = DpSize(width = 12.dp, height = 6.dp),
                        textStyle = MaterialTheme.typography.bodySmall,
                        cornerRadius = 14.dp,
                        trailingIcon = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Default.Clear, contentDescription = "清空搜索")
                                }
                                Icon(Icons.Default.Search, contentDescription = "搜索", modifier = Modifier.padding(end = 12.dp))
                            }
                        })
                }
                if (available.loading) item("loading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                available.error?.let { message -> item("error") { RepositoryFeedback(message, !available.loading) { catalog.loadRepos(true) } } }
                if (candidates.isEmpty() && available.loaded && !available.loading) item("no-candidates") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                        Text(if (query.isNotBlank()) "没有匹配的仓库" else "没有更多可选仓库",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(candidates, key = { "candidate:${it.path}" }) { repo ->
                    RepoCard(repo, isPinned = false, pinEnabled = accountReady, onPinChange = { workbench.setPinned(repo, it) }) {
                        navController.navigate(Routes.repoDetail(repo.path, repo.isSecretRepository))
                    }
                }
            },
        ) { repo, handle ->
            ListItem(headlineContent = { Text(repo.name.ifBlank { repo.path.substringAfterLast('/') },
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium) },
                supportingContent = { Text(repo.path, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant) }, trailingContent = {
                    if (handle != null) handle() else RepositoryPinButton(repo, true, accountReady) { workbench.setPinned(repo, it) }
                })
        }
    }
}

@Composable
fun MyGroupsScreen(navController: NavController, catalog: WorkbenchCatalogViewModel) {
    val state by catalog.groups.collectAsState()
    LaunchedEffect(catalog) { catalog.loadGroups() }
    HomeSettingsPage("我的组织", navController,
        actions = { IconButton(onClick = { catalog.loadGroups(true) }, enabled = !state.loading) {
            Icon(Icons.Default.Refresh, contentDescription = "刷新我的组织")
        } }) { modifier ->
        LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.loading) item("loading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            state.error?.let { message -> item("error") { RepositoryFeedback(message, !state.loading) { catalog.loadGroups(true) } } }
            if (state.loaded && state.items.isEmpty() && !state.loading) item("empty") {
                Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                    Text("当前账号尚未加入组织", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(state.items, key = { it.path.ifBlank { it.name } }) { group ->
                GroupCard(group) {
                    val path = group.path.ifBlank { group.name }
                    if (path.isNotBlank()) navController.navigate(Routes.groupRepos(path))
                }
            }
        }
    }
}

@Composable
fun GroupCard(group: Group, onClick: () -> Unit = {}) {
    val description = group.description?.takeIf(String::isNotBlank)
    CnbSolidCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp) {
        ListItem(headlineContent = { Text(group.name.ifBlank { group.path },
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium) },
            supportingContent = description?.let { { Text(it, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant) } },
            leadingContent = { CnbAvatar(avatarUrl = group.avatar, identityPath = group.path.ifBlank { group.name },
                displayName = group.name, modifier = Modifier.size(40.dp), logoSize = "s") },
            trailingContent = { Icon(Icons.Default.ChevronRight, contentDescription = null) },
            modifier = Modifier.fillMaxWidth().clickable(onClick = onClick))
    }
}
