package top.maimaioo.cnbapp.android.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.openDiagnostics
import top.maimaioo.cnbapp.android.ui.components.CnbSolidCard
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator

/**
 * 登录页：当前开放 CNB OAuth 授权登录。
 */
@Composable
fun LoginScreen(
    authViewModel: AuthViewModel,
    onOpenUpdate: () -> Unit,
) {
    val context = LocalContext.current
    val loading by authViewModel.loading.collectAsState()
    val authorizing by authViewModel.isAuthorizing.collectAsState()
    val deviceAuthorization by authViewModel.deviceAuthorization.collectAsState()
    val error by authViewModel.error.collectAsState()
    val authorization = deviceAuthorization

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            // Logo
            Box(
                modifier = Modifier
                    .size(76.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(20.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "CNB",
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = "欢迎使用 CNB",
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "云原生构建 · 代码托管 · 一站式研发",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(16.dp))

            CnbSolidCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 16.dp,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    text = "本软件为第三方开发的非官方客户端，与 CNB 官方无关。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            // 微信登录暂不开放：尚未接入服务端身份交换和 CNB 账号绑定流程。

            // CNB 设备授权登录
            Button(
                onClick = {
                    authViewModel.clearError()
                    authViewModel.loginWithCNB()
                },
                enabled = !loading && !authorizing,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                cornerRadius = 14.dp,
            ) {
                Text(
                    if (authorizing) "等待 CNB 授权" else "使用 CNB 账号授权登录",
                    style = MaterialTheme.typography.titleSmall,
                )
            }

            if (authorization != null) {
                Spacer(modifier = Modifier.height(16.dp))
                DeviceAuthorizationCard(
                    userCode = authorization.userCode,
                    onReopenBrowser = authViewModel::reopenVerificationPage,
                    onCopyLink = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(
                            ClipData.newPlainText(
                                "CNB 授权链接",
                                authorization.verificationUriComplete,
                            ),
                        )
                        Toast.makeText(context, "授权链接已复制", Toast.LENGTH_SHORT).show()
                    },
                    onShareLink = {
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, authorization.verificationUriComplete)
                        }
                        context.startActivity(Intent.createChooser(shareIntent, "分享授权链接"))
                    },
                    onCancel = authViewModel::cancelAuthorization,
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (loading) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp))
            }

            if (error != null) {
                Spacer(modifier = Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.errorContainer)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = error.orEmpty(),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }

            TextButton(onClick = onOpenUpdate) {
                Text("检查应用更新", style = MaterialTheme.typography.labelMedium)
            }

            if (AppDiagnostics.enabled) {
                TextButton(
                    onClick = { openDiagnostics(context) },
                    modifier = Modifier.widthIn(min = 160.dp),
                ) {
                    Text("诊断日志", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/**
 * 设备授权等待卡片：展示 user_code，并提供打开、复制、分享和取消入口。
 * 授权期间应用在后台轮询令牌端点，无需用户手动回跳。
 */
@Composable
private fun DeviceAuthorizationCard(
    userCode: String,
    onReopenBrowser: () -> Unit,
    onCopyLink: () -> Unit,
    onShareLink: () -> Unit,
    onCancel: () -> Unit,
) {
    CnbSolidCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        contentPadding = PaddingValues(14.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "选择一种方式完成授权",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = userCode,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 26.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            )
            Text(
                text = "推荐分享到自己的微信，在微信中打开后使用当前身份一键登录。授权链接含本次授权码，请只发送给自己。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall,
                lineHeight = 17.sp,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                TextButton(onClick = onReopenBrowser) {
                    Text("打开授权页", style = MaterialTheme.typography.labelMedium)
                }
                TextButton(onClick = onCopyLink) {
                    Text("复制链接", style = MaterialTheme.typography.labelMedium)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                TextButton(onClick = onShareLink) {
                    Text("分享授权链接", style = MaterialTheme.typography.labelMedium)
                }
                TextButton(onClick = onCancel) {
                    Text("取消", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
