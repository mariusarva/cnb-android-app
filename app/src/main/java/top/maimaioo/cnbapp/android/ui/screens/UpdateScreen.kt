package top.maimaioo.cnbapp.android.ui.screens

import top.maimaioo.cnbapp.android.ui.components.MarkdownContent
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.ui.components.CnbIconTile
import top.maimaioo.cnbapp.android.ui.components.CnbSolidCard
import top.maimaioo.cnbapp.android.ui.viewmodel.UpdateViewModel
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar

@Composable
fun UpdateScreen(
    navController: NavController,
    onSwitchAccount: () -> Unit,
    updateViewModel: UpdateViewModel = viewModel(),
) {
    val state by updateViewModel.state.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val isRequiredUpdate = state.update?.required == true
    val busy = state.isChecking || state.isResolvingAccount || state.isClaimingInvitation || state.isDownloading
    LaunchedEffect(Unit) { updateViewModel.checkForUpdates() }

    BackHandler(enabled = isRequiredUpdate) {}

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "应用更新",
                navigationIcon = {
                    IconButton(
                        onClick = { navController.popBackStack() },
                        enabled = !isRequiredUpdate,
                    ) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { updateViewModel.checkForUpdates() },
                        enabled = !busy && state.retryAfterSeconds == 0L,
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "检查更新")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CnbSolidCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 16.dp,
                contentPadding = PaddingValues(14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("CNB 第三方非官方客户端", style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold)
                    Text(
                        "当前版本 ${state.currentVersionName} (${state.currentVersionCode})",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.selectedChannel == "release",
                    onClick = { updateViewModel.selectChannel("release") },
                    enabled = !busy && !isRequiredUpdate,
                    label = { Text("Release") },
                )
                FilterChip(
                    selected = state.selectedChannel == "alpha",
                    onClick = { updateViewModel.selectChannel("alpha") },
                    enabled = !busy && !isRequiredUpdate,
                    label = { Text("Alpha") },
                    leadingIcon = if ("alpha" in state.eligibleChannels) null else {
                        { Icon(Icons.Filled.Key, contentDescription = null) }
                    },
                )
            }

            if (state.selectedChannel == "alpha" || BuildConfig.CNB_UPDATE_CHANNEL == "alpha") {
                AlphaEligibilityPanel(state, updateViewModel, onSwitchAccount)
            }

            if (BuildConfig.CNB_UPDATE_CHANNEL == "alpha" && state.selectedChannel == "release") {
                Text(
                    "当前安装包仍是 Alpha 版本。切换到 Release 更新通道不会自动降级 APK；若正式版 versionCode 较低，需先卸载再安装。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            if (state.isChecking) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.padding(end = 8.dp),
                        size = 20.dp,
                    )
                    Text("正在检查更新", style = MaterialTheme.typography.bodySmall)
                }
            }

            state.error?.let {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.errorContainer)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(it, color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.labelSmall)
                }
            }

            state.update?.let { update ->
                CnbSolidCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 16.dp,
                    contentPadding = PaddingValues(14.dp),
                ) {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CnbIconTile(icon = Icons.Filled.SystemUpdate, size = 32.dp)
                            Text(
                                if (update.required) "必须更新" else "发现 ${update.channel.uppercase()} 更新",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("版本 ${update.versionName} (${update.versionCode})",
                            style = MaterialTheme.typography.labelSmall)
                        Text(
                            "安装包大小 ${formatBytes(update.sizeBytes)}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall,
                        )
                        if (update.required) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                "当前版本已停止支持，请完成更新后继续使用。",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        if (update.releaseNotes.isNotBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("更新内容", style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold)
                            Spacer(modifier = Modifier.height(4.dp))
                            MarkdownContent(update.releaseNotes)
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        when {
                            state.isDownloading -> {
                                LinearProgressIndicator(
                                    progress = state.downloadProgress / 100f,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Text("正在下载 ${state.downloadProgress}%",
                                    style = MaterialTheme.typography.labelSmall)
                            }
                            state.downloaded -> {
                                Button(
                                    onClick = { updateViewModel.install(context) },
                                    modifier = Modifier.fillMaxWidth().height(46.dp),
                                    cornerRadius = 14.dp,
                                ) {
                                    Icon(Icons.Filled.SystemUpdate, contentDescription = null)
                                    Text("安装更新", style = MaterialTheme.typography.titleSmall,
                                        modifier = Modifier.padding(start = 8.dp))
                                }
                            }
                            else -> {
                                Button(
                                    onClick = { updateViewModel.downloadUpdate() },
                                    modifier = Modifier.fillMaxWidth().height(46.dp),
                                    cornerRadius = 14.dp,
                                ) {
                                    Icon(Icons.Filled.Download, contentDescription = null)
                                    Text("下载并校验 APK", style = MaterialTheme.typography.titleSmall,
                                        modifier = Modifier.padding(start = 8.dp))
                                }
                            }
                        }
                    }
                }
            }

            if (state.upToDate) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CnbIconTile(icon = Icons.Filled.CheckCircle, size = 28.dp)
                    Text(
                        if (BuildConfig.CNB_UPDATE_CHANNEL == "alpha" && state.selectedChannel == "release") {
                            "没有可直接覆盖安装的 Release 更新"
                        } else {
                            "已是 ${state.selectedChannel.uppercase()} 最新版本"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }

            Text(
                "安装更新时仍需在 Android 系统安装器中确认。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024f * 1024f))
    bytes >= 1024L -> "%.1f KB".format(bytes / 1024f)
    else -> "$bytes B"
}
