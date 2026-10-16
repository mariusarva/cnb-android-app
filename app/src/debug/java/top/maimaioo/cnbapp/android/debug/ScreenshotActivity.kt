package top.maimaioo.cnbapp.android.debug

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.maimaioo.cnbapp.android.data.model.Build
import top.maimaioo.cnbapp.android.data.model.Group
import top.maimaioo.cnbapp.android.data.model.Issue
import top.maimaioo.cnbapp.android.data.model.Note
import top.maimaioo.cnbapp.android.data.model.Repo
import top.maimaioo.cnbapp.android.data.model.User
import top.maimaioo.cnbapp.android.ui.format.rememberIssueTabLabel
import top.maimaioo.cnbapp.android.ui.screens.BuildCard
import top.maimaioo.cnbapp.android.ui.components.CommentCard
import top.maimaioo.cnbapp.android.ui.screens.GroupCard
import top.maimaioo.cnbapp.android.ui.screens.IssueRow
import top.maimaioo.cnbapp.android.ui.components.RepoCard
import top.maimaioo.cnbapp.android.ui.theme.CNBTheme

class ScreenshotActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = intent.getStringExtra("page") ?: "home"
        setContent {
            CNBTheme(darkTheme = false) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    ScreenshotScreen(page)
                }
            }
        }
    }
}

private data class DebugTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val icon: ImageVector,
)

private fun debugTabs(issueLabel: String) = listOf(
    DebugTab("home", "首页", Icons.Filled.Home, Icons.Outlined.Home),
    DebugTab("repos", "仓库", Icons.Filled.Folder, Icons.Outlined.Folder),
    DebugTab("issues", issueLabel, Icons.Filled.CheckCircle, Icons.Outlined.CheckCircle),
    DebugTab("builds", "构建", Icons.Filled.Build, Icons.Outlined.Build),
    DebugTab("profile", "我的", Icons.Filled.Person, Icons.Outlined.Person),
)

private val demoUser = User(
    id = 1,
    username = "maimai06",
    nickname = "开发者",
    bio = "用移动端查看代码与研发进度",
    followerCount = 18,
    followingCount = 26,
)

private val demoGroup = Group(
    id = 1,
    name = "wuyin.keji",
    path = "wuyin.keji",
    subRepoCount = 12,
    memberCount = 6,
)

private val demoRepos = listOf(
    Repo(
        id = 1,
        name = "cnb-android-app",
        path = "wuyin.keji/Tools/cnb-android-app",
        description = "第三方 CNB Android 客户端",
        language = "Kotlin",
        visibility = "public",
        default_branch = "main",
        star_count = 8,
        fork_count = 2,
        issue_count = 4,
    ),
    Repo(
        id = 2,
        name = "cloud-toolkit",
        path = "wuyin.keji/Tools/cloud-toolkit",
        description = "研发工具与自动化脚本",
        language = "TypeScript",
        visibility = "private",
        default_branch = "main",
        star_count = 3,
        fork_count = 1,
        issue_count = 2,
    ),
    Repo(
        id = 3,
        name = "docs",
        path = "wuyin.keji/Docs/handbook",
        description = "团队开发文档与规范",
        language = "Markdown",
        visibility = "private",
        star_count = 5,
        fork_count = 0,
    ),
)

private val demoIssues = listOf(
    Issue(id = 1, number = "18", title = "接入 OAuth Device Flow 双模式", state = "open", comments = 3, author = demoUser),
    Issue(id = 2, number = "16", title = "完善仓库代码浏览与分支切换", state = "open", comments = 2, author = demoUser),
    Issue(id = 3, number = "12", title = "优化构建记录状态展示", state = "open", comments = 5, author = demoUser),
)

private val demoBuilds = listOf(
    Build(sn = "#104", pipeline_name = "Android Debug", status = "success", branch = "main", finished_at = "2026-09-14 16:36"),
    Build(sn = "#103", pipeline_name = "Unit Tests", status = "success", branch = "oauth-pkce", finished_at = "2026-09-14 15:58"),
    Build(sn = "#102", pipeline_name = "Lint Check", status = "running", branch = "oauth-pkce"),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScreenshotScreen(page: String) {
    if (page == "issue-detail") {
        DemoIssueDetail()
        return
    }

    val tabs = debugTabs(rememberIssueTabLabel())
    val selected = tabs.firstOrNull { it.route == page } ?: tabs.first()
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(selected.label, fontWeight = FontWeight.Bold)
                        Text("Debug 功能预览", fontSize = 11.sp, fontWeight = FontWeight.Normal)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            )
        },
        bottomBar = {
            NavigationBar {
                tabs.forEach { tab ->
                    NavigationBarItem(
                        selected = tab.route == selected.route,
                        onClick = {},
                        icon = { Icon(if (tab.route == selected.route) tab.selectedIcon else tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            when (selected.route) {
                "repos" -> DemoRepos()
                "issues" -> DemoIssues()
                "builds" -> DemoBuilds()
                "profile" -> DemoProfile()
                else -> DemoHome()
            }
        }
    }
}

@Composable
private fun DemoHome() {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            ) {
                Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(52.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("开", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text("你好，${demoUser.nickname}", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text("@${demoUser.username}", fontSize = 13.sp)
                    }
                }
            }
        }
        item { Text("我的组织", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        item { GroupCard(demoGroup) }
        item { Text("最近仓库", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
        items(demoRepos.take(2), key = { it.id }) { RepoCard(it) }
    }
}

@Composable
private fun DemoRepos() {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text("共 ${demoRepos.size} 个仓库", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(demoRepos, key = { it.id }) { RepoCard(it) }
    }
}

@Composable
private fun DemoIssues() {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FilterChip(selected = true, onClick = {}, label = { Text("开启 (${demoIssues.size})") })
            FilterChip(selected = false, onClick = {}, label = { Text("已关闭 (1)") })
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(demoIssues, key = { it.id }) { IssueRow(it) }
        }
    }
}

@Composable
private fun DemoBuilds() {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text("最近构建", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(demoBuilds, key = { it.sn }) { BuildCard(it) }
    }
}

@Composable
private fun DemoProfile() {
    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(modifier = Modifier.height(24.dp))
        Box(
            modifier = Modifier.size(88.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Text("开", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(demoUser.nickname, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("@${demoUser.username}", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.height(8.dp))
        Text(demoUser.bio.orEmpty(), fontSize = 13.sp)
        Spacer(modifier = Modifier.height(28.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            ProfileStat("关注", demoUser.followingCount)
            ProfileStat("粉丝", demoUser.followerCount)
        }
        Spacer(modifier = Modifier.height(28.dp))
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("CNB Android 客户端", fontWeight = FontWeight.Medium)
                Text("本软件为第三方开发的非官方客户端，与 CNB 官方无关。\n版本 1.0.0 · 使用 CNB Open API", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ProfileStat(label: String, value: Int) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value.toString(), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DemoIssueDetail() {
    val comments = listOf(
        Note(id = 1, author = demoUser, created_at = "2026-09-14 15:20", body = "CNB public client 需要明确登记为 none；默认使用 AuthService Broker。"),
        Note(id = 2, author = User(username = "reviewer"), created_at = "2026-09-14 16:05", body = "一个 OAuth 应用可以配置多个 redirect_uri。"),
    )
    var comment by remember { mutableStateOf("") }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Issue #18", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Debug 功能预览", fontSize = 11.sp, fontWeight = FontWeight.Normal)
                    }
                },
                navigationIcon = { IconButton(onClick = {}) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") } },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary,
                    navigationIconContentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            )
        },
        bottomBar = {
            Surface(shadowElevation = 3.dp) {
                Row(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = comment,
                        onValueChange = { comment = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("写下你的评论…") },
                        maxLines = 2,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    IconButton(onClick = {}) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送") }
                }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("接入 OAuth Device Flow 双模式", modifier = Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("@${demoUser.username} · #18 · open", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("支持 AuthService Broker 与 CNB public client 两种显式模式。", fontSize = 14.sp)
                    }
                }
            }
            item { Text("评论 (${comments.size})", fontWeight = FontWeight.Medium) }
            items(comments, key = { it.id }) { CommentCard(it) }
        }
    }
}
