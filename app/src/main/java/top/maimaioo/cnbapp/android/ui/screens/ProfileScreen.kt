package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.data.model.User
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel
import top.maimaioo.cnbapp.android.ui.navigation.Routes
import top.maimaioo.cnbapp.android.ui.components.CnbAvatar
import top.maimaioo.cnbapp.android.ui.components.CnbIconTile
import top.maimaioo.cnbapp.android.ui.components.CnbSolidCard
import top.maimaioo.cnbapp.android.ui.components.CnbStat
import top.maimaioo.cnbapp.android.ui.components.cnbUserAvatarUrl
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon

/**
 * 我的 Tab：个人资料、设置、应用更新、退出登录。
 */
@Composable
fun ProfileScreen(navController: NavController, authViewModel: AuthViewModel) {
    val user by authViewModel.currentUser.collectAsState()
    val loading by authViewModel.loading.collectAsState()
    val isLoggedIn by authViewModel.isLoggedIn.collectAsState()
    val error by authViewModel.error.collectAsState()

    ProfileContent(
        user = user,
        loading = loading,
        isLoggedIn = isLoggedIn,
        error = error,
        onRetry = authViewModel::loadCurrentUser,
        onLogout = authViewModel::logout,
        onOpenSettings = { navController.navigate(Routes.SETTINGS) },
        onOpenUpdate = { navController.navigate(Routes.UPDATE) },
    )
}

/** 资料与设置共用一个滚动区域，小屏、大字体和较长简介下仍可访问页尾操作。 */
@Composable
internal fun ProfileContent(
    user: User?,
    loading: Boolean,
    isLoggedIn: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenSettings: () -> Unit = {},
    onOpenUpdate: () -> Unit = {},
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 112.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(24.dp))

        // 头像
        CnbAvatar(
            avatarUrl = cnbUserAvatarUrl(user?.username) ?: user?.avatar,
            identityPath = user?.username,
            displayName = user?.nickname ?: user?.username.orEmpty(),
            modifier = Modifier.size(96.dp),
            logoSize = "l",
            useLogoFallback = false,
        )

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = user?.nickname?.takeIf(String::isNotBlank)
                ?: user?.username?.takeIf(String::isNotBlank)
                ?: when {
                    !isLoggedIn -> "未登录"
                    loading -> "正在加载资料"
                    else -> "已登录"
                },
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold
        )

        Text(
            text = user?.username?.let { "@$it" } ?: if (isLoggedIn) "账号资料暂不可用" else "@-",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (isLoggedIn && user == null) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.padding(top = 12.dp).size(20.dp),
                    strokeWidth = 2.dp,
                )
            } else {
                Text(
                    text = error ?: "无法获取账号资料，请检查网络后重试。",
                    modifier = Modifier.padding(top = 8.dp),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = onRetry) {
                    Text("重试加载资料")
                }
            }
        }

        if (isLoggedIn && user != null) {
            if (loading) {
                Text(
                    text = "正在刷新资料…",
                    modifier = Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (error != null) {
                Text(
                    text = "${error} 当前显示上次保存的资料。",
                    modifier = Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(onClick = onRetry) {
                    Text("重试刷新资料")
                }
            }
        }

        if (!user?.bio.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = user?.bio.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        // 统计
        if (user != null) {
            val repoCount = user?.repoCount?.takeIf { it > 0 }
                ?: user?.repositoryCount
                ?: 0
            CnbSolidCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    StatItem("关注", user?.followingCount ?: 0)
                    StatItem("粉丝", user?.followerCount ?: 0)
                    StatItem("仓库", repoCount)
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        CnbSolidCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp, onClick = onOpenSettings) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CnbIconTile(Icons.Filled.Settings, size = 30.dp)
                Text("设置", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                Icon(Icons.AutoMirrored.Filled.ArrowForwardIos, contentDescription = null,
                    modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 应用更新
        CnbSolidCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp, onClick = onOpenUpdate) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CnbIconTile(Icons.Filled.SystemUpdate, size = 30.dp)
                Text("应用更新", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                Icon(Icons.AutoMirrored.Filled.ArrowForwardIos, contentDescription = null,
                    modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 退出登录
        if (isLoggedIn) {
            Button(
                onClick = onLogout,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp),
                colors = ButtonDefaults.buttonColors(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                )
            ) {
                Icon(Icons.Filled.Logout, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("退出登录")
            }
        }
    }
}

@Composable
fun StatItem(label: String, count: Int) {
    CnbStat(label = label, value = count.toString())
}
