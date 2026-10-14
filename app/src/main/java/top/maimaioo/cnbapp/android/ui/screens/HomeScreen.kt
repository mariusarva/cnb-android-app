package top.maimaioo.cnbapp.android.ui.screens

import top.maimaioo.cnbapp.android.ui.components.RepoCard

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.data.model.Group
import top.maimaioo.cnbapp.android.data.model.Repo
import top.maimaioo.cnbapp.android.ui.components.CnbAvatar
import top.maimaioo.cnbapp.android.ui.components.cnbUserAvatarUrl
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.MainViewModel
import top.maimaioo.cnbapp.android.ui.navigation.Routes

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
                    CnbAvatar(
                        avatarUrl = cnbUserAvatarUrl(user?.username) ?: user?.avatar,
                        identityPath = user?.username,
                        displayName = user?.nickname ?: user?.username.orEmpty(),
                        modifier = Modifier.size(52.dp),
                        logoSize = "s",
                        useLogoFallback = false,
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
            GroupCard(group) {
                val groupPath = group.path.ifBlank { group.name }
                if (groupPath.isNotBlank()) {
                    navController.navigate(Routes.groupRepos(groupPath))
                }
            }
        }

        // 最近仓库
        item {
            Text("我的仓库", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
        items(myRepos) { repo ->
            RepoCard(repo) {
                navController.navigate(Routes.repoDetail(repo.path, repo.isSecretRepository))
            }
        }
    }
}

@Composable
fun GroupCard(group: Group, onClick: () -> Unit = {}) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CnbAvatar(
                avatarUrl = group.avatar,
                identityPath = group.path.ifBlank { group.name },
                displayName = group.name,
                modifier = Modifier.size(40.dp),
                logoSize = "s",
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(group.name, fontWeight = FontWeight.Medium)
                Text(
                    text = "${group.memberCount} 位成员 · 点击查看可见仓库",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
