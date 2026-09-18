package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.maimaioo.cnbapp.android.auth.DeviceAuthorizationStatus
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel

/** CNB device authorization login screen. */
@Composable
fun LoginScreen(
    authViewModel: AuthViewModel,
    onOpenUpdate: () -> Unit,
) {
    val loading by authViewModel.loading.collectAsState()
    val authorizing by authViewModel.isAuthorizing.collectAsState()
    val authorization by authViewModel.deviceAuthorization.collectAsState()
    val authorizationStatus by authViewModel.authorizationStatus.collectAsState()
    val error by authViewModel.error.collectAsState()

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Surface(
                modifier = Modifier.size(88.dp),
                color = MaterialTheme.colorScheme.primary,
                shape = RoundedCornerShape(22.dp),
            ) {
                androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "CNB",
                        color = Color.White,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
            Text(text = "欢迎使用 CNB", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "云原生构建 · 代码托管 · 一站式研发",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(20.dp))

            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(8.dp),
            ) {
                Text(
                    text = "本软件为第三方开发的非官方客户端，与 CNB 官方无关。",
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            Spacer(modifier = Modifier.height(32.dp))

            if (authorization != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("请在浏览器中完成 CNB 授权", fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("设备码", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                        Text(
                            text = authorization!!.userCode,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 2.sp,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = authorization!!.verificationUri,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = authViewModel::openDeviceAuthorization,
                    enabled = authorizing,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    androidx.compose.material3.Icon(
                        imageVector = Icons.Outlined.OpenInBrowser,
                        contentDescription = null,
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    Text("打开授权页面", fontSize = 17.sp)
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = when (authorizationStatus) {
                        DeviceAuthorizationStatus.SlowDown -> "授权服务请求较忙，正在降低检查频率..."
                        else -> "已发起授权，完成后应用会自动登录。"
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                )
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = authViewModel::cancelAuthorization, enabled = authorizing) {
                    Text("取消授权")
                }
            } else {
                OutlinedButton(
                    onClick = {
                        authViewModel.clearError()
                        authViewModel.loginWithCNB()
                    },
                    enabled = !loading && !authorizing,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text(if (authorizing) "正在准备授权" else "使用 CNB 账号授权登录", fontSize = 17.sp)
                }
            }

            if (loading || (authorizing && authorization == null)) {
                Spacer(modifier = Modifier.height(16.dp))
                CircularProgressIndicator(modifier = Modifier.size(28.dp))
            }

            if (error != null) {
                Spacer(modifier = Modifier.height(16.dp))
                Text(text = error.orEmpty(), color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            }

            Spacer(modifier = Modifier.height(8.dp))
            TextButton(onClick = onOpenUpdate) {
                Text("检查应用更新")
            }
        }
    }
}
