package top.maimaioo.cnbapp.android.ui.screens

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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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

    LaunchedEffect(state.update?.versionCode, state.update?.channel) {
        if (state.update != null && !state.downloaded && !state.isDownloading) {
            updateViewModel.downloadUpdate()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("应用更新") },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { updateViewModel.checkForUpdates() },
                        enabled = !state.isChecking && !state.isDownloading,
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
            Text(
                text = "CNB 第三方非官方客户端",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = "当前版本 ${state.currentVersionName} (${state.currentVersionCode}) · 默认检查 Release",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (state.isChecking) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.padding(end = 12.dp).height(24.dp))
                    Text("正在检查更新")
                }
            }

            state.error?.let { message ->
                Text(message, color = MaterialTheme.colorScheme.error)
            }

            state.update?.let { update ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.SystemUpdate, contentDescription = null)
                            Text(
                                text = "发现 ${update.channel.uppercase()} 更新",
                                modifier = Modifier.padding(start = 8.dp),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(update.releaseName)
                        Text(
                            text = "版本 ${update.versionName} (${update.versionCode})",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (update.releaseNotes.isNotBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(update.releaseNotes)
                        }
                        if (state.isDownloading) {
                            Spacer(modifier = Modifier.height(12.dp))
                            LinearProgressIndicator(
                                progress = state.downloadProgress / 100f,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text("正在下载 ${state.downloadProgress}%")
                        } else if (state.downloaded) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(
                                onClick = { updateViewModel.install(context) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Filled.SystemUpdate, contentDescription = null)
                                Text("安装更新", modifier = Modifier.padding(start = 8.dp))
                            }
                        } else {
                            Spacer(modifier = Modifier.height(12.dp))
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
            } ?: run {
                if (state.upToDate) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null)
                        Text("已是 ${state.channel.uppercase()} 最新版本", modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Key, contentDescription = null)
                        Text("Alpha / Debug 版本", modifier = Modifier.padding(start = 8.dp))
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "邀请码由更新服务校验。客户端不会保存邀请码，服务端决定授权的更新通道。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                updateViewModel.checkForUpdates(inviteCode)
                                inviteCode = ""
                            },
                            enabled = inviteCode.isNotBlank() && !state.isChecking && !state.isDownloading,
                        ) {
                            Text("验证并检查")
                        }
                        if (state.hasGrant) {
                            OutlinedButton(onClick = { updateViewModel.clearGrant() }) {
                                Text("清除授权")
                            }
                        }
                    }
                    if (state.hasGrant) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            "已启用 ${state.channel.uppercase()} 更新授权",
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            Text(
                "Android 不允许普通应用静默安装更新。下载并校验完成后，仍需通过系统安装器确认；Release 包还必须使用与已安装版本一致的签名。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
