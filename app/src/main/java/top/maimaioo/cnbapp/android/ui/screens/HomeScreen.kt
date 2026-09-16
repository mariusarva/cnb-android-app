package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.data.model.Group
import top.maimaioo.cnbapp.android.data.model.Repo
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.MainViewModel
import coil.compose.AsyncImage

/**
 * 首页：展示我的组织与最近仓库。
 */
@Composable
fun HomeScreen(navController: NavController, authViewModel: AuthViewModel) {
    val mainViewModel: MainViewModel = viewModel()
    val myRepos by mainViewModel.myRepos.collectAsState()
    val myGroups by mainViewModel.myGroups.collectAsState()
    val loading by mainViewModel.loading.collectAsState()
    val user by authViewModel.currentUser.collectAsState()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 欢迎卡片
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AsyncImage(
                        model = user?.avatar,
                        contentDescription = null,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape),
                        contentScale = ContentScale.Crop
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "你好，${user?.nickname ?: "开发者"}",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "@${user?.username ?: "-"}",
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }

        // 我的组织
        item {
            Text("我的组织", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
        items(myGroups, key = { it.id }) { group ->
            GroupCard(group)
        }

        // 最近仓库
        item {
            Text("我的仓库", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
        items(myRepos, key = { it.id }) { repo ->
            RepoCard(repo) {
                navController.navigate("repo/${repo.path}")
            }
        }
    }
}

@Composable
fun GroupCard(group: Group) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncImage(
                model = group.avatar,
                contentDescription = null,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape),
                contentScale = ContentScale.Crop
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(group.name, fontWeight = FontWeight.Medium)
                Text(
                    text = "${group.subRepoCount} 个仓库 · ${group.memberCount} 位成员",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun RepoCard(repo: Repo, onClick: () -> Unit = {}) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = repo.path,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.weight(1f))
                if (repo.visibility == "private") {
                    Icon(
                        Icons.Filled.Lock,
                        contentDescription = "私有",
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            if (!repo.description.isNullOrBlank()) {
                Text(
                    text = repo.description,
                    fontSize = 13.sp,
                    maxLines = 2,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("★ ${repo.star_count}", fontSize = 12.sp)
                Text("⑂ ${repo.fork_count}", fontSize = 12.sp)
                Text(repo.language ?: "", fontSize = 12.sp)
            }
        }
    }
}
