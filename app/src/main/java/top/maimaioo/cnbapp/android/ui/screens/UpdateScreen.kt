package top.maimaioo.cnbapp.android.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import top.maimaioo.cnbapp.android.ui.viewmodel.UpdateViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateScreen(
    navController: NavController,
    updateViewModel: UpdateViewModel = viewModel(),
) {
    val state by updateViewModel.state.collectAsState()
    var inviteCode by remember { mutableStateOf("") }
    val context = androidx.compose.ui.platform.LocalContext.current
    val isRequiredUpdate = state.update?.required == true

    BackHandler(enabled = isRequiredUpdate) {}

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("应用更新") },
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
                        enabled = !state.isChecking && !state.isDownloading && state.retryAfterSeconds == 0L,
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
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("CNB 第三方非官方客户端", style = MaterialTheme.typography.titleMedium)
            Text(
                "当前版本 ${state.currentVersionName} (${state.currentVersionCode})",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.selectedChannel == "release",
                    onClick = { updateViewModel.selectChannel("release") },
                    enabled = !state.isChecking && !state.isDownloading && !isRequiredUpdate,
                    label = { Text("Release") },
                )
                FilterChip(
                    selected = state.selectedChannel == "alpha",
                    onClick = { updateViewModel.selectChannel("alpha") },
                    enabled = !state.isChecking && !state.isDownloading && !isRequiredUpdate,
                    label = { Text("Alpha") },
                    leadingIcon = if ("alpha" in state.eligibleChannels) null else {
                        { Icon(Icons.Filled.Key, contentDescription = null) }
                    },
                )
            }

            if (state.isChecking) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.padding(end = 12.dp).height(24.dp),
                    )
                    Text("正在检查更新")
                }
            }

            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            state.update?.let { update ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.SystemUpdate, contentDescription = null)
                            Text(
                                if (update.required) "必须更新" else "发现 ${update.channel.uppercase()} 更新",
                                modifier = Modifier.padding(start = 8.dp),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("版本 ${update.versionName} (${update.versionCode})")
                        Text(
                            "安装包大小 ${formatBytes(update.sizeBytes)}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (update.required) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                "当前版本已停止支持，请完成更新后继续使用。",
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (update.releaseNotes.isNotBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("更新内容", style = MaterialTheme.typography.titleSmall)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(update.releaseNotes)
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        when {
                            state.isDownloading -> {
                                LinearProgressIndicator(
                                    progress = state.downloadProgress / 100f,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Text("正在下载 ${state.downloadProgress}%")
                            }
                            state.downloaded -> {
                                Button(
                                    onClick = { updateViewModel.install(context) },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(Icons.Filled.SystemUpdate, contentDescription = null)
                                    Text("安装更新", modifier = Modifier.padding(start = 8.dp))
                                }
                            }
                            else -> {
                                Button(
                                    onClick = { updateViewModel.downloadUpdate() },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(Icons.Filled.Download, contentDescription = null)
                                    Text("下载并校验 APK", modifier = Modifier.padding(start = 8.dp))
                                }
                            }
                        }
                    }
                }
            }

            if (state.selectedChannel == "alpha" && "alpha" !in state.eligibleChannels) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Key, contentDescription = null)
                            Text("登记 Alpha 邀请码", modifier = Modifier.padding(start = 8.dp))
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedTextField(
                            value = inviteCode,
                            onValueChange = { inviteCode = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("邀请码") },
                            visualTransformation = PasswordVisualTransformation(),
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = { updateViewModel.checkForUpdates("alpha", inviteCode) },
                            enabled = inviteCode.isNotBlank() && !state.isChecking &&
                                !state.isDownloading && state.retryAfterSeconds == 0L,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("登记并检查 Alpha 更新")
                        }
                    }
                }
            }

            if (state.upToDate) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null)
                    Text(
                        "已是 ${state.selectedChannel.uppercase()} 最新版本",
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
