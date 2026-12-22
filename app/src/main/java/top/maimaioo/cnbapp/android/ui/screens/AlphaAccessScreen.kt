package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.collect
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.openDiagnostics
import top.maimaioo.cnbapp.android.repository.AlphaEligibilityState
import top.maimaioo.cnbapp.android.ui.components.CnbIconTile
import top.maimaioo.cnbapp.android.ui.components.CnbSolidCard
import top.maimaioo.cnbapp.android.ui.viewmodel.UpdateUiState
import top.maimaioo.cnbapp.android.ui.viewmodel.UpdateViewModel
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.TextField

/** 登录后的账号资格入口；只有服务端明确无资格时才显示邀请码认领。 */
@Composable
fun AlphaAccessScreen(
    updateViewModel: UpdateViewModel,
    onSwitchAccount: () -> Unit,
    onOpenUpdate: () -> Unit,
) {
    val state by updateViewModel.state.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, updateViewModel) {
        // 取消和冷却结束会回到待验证；仅当前资格页恢复，隐藏页面不启动请求。
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            updateViewModel.state.collect { current ->
                if (current.alphaEligibility == AlphaEligibilityState.NotChecked) {
                    updateViewModel.retryAlphaEligibility()
                }
            }
        }
    }
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            CnbIconTile(icon = Icons.Filled.Key, size = 48.dp)
            Spacer(Modifier.height(12.dp))
            Text("Alpha 账号资格", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            AlphaEligibilityPanel(state, updateViewModel, onSwitchAccount)
            state.error?.let {
                Spacer(Modifier.height(10.dp))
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
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = onOpenUpdate) {
                Text("检查 Release 更新", style = MaterialTheme.typography.labelMedium)
            }
            if (AppDiagnostics.enabled) {
                TextButton(onClick = { openDiagnostics(context) }) {
                    Text("诊断日志", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/** 资格恢复和认领共用一套展示，避免更新页把服务异常误写成无资格。 */
@Composable
internal fun AlphaEligibilityPanel(
    state: UpdateUiState,
    updateViewModel: UpdateViewModel,
    onSwitchAccount: () -> Unit,
) {
    var invitationCode by remember { mutableStateOf("") }
    val busy = state.isChecking || state.isResolvingAccount || state.isClaimingInvitation
    val eligibility = state.alphaEligibility
    LaunchedEffect(eligibility) {
        if (eligibility == AlphaEligibilityState.Eligible || eligibility == AlphaEligibilityState.SignedOut) invitationCode = ""
    }
    CnbSolidCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 16.dp,
        contentPadding = PaddingValues(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (eligibility) {
                AlphaEligibilityState.NotChecked -> Text("账号 Alpha 资格尚未验证。",
                    style = MaterialTheme.typography.bodySmall)
                AlphaEligibilityState.Checking,
                AlphaEligibilityState.RecoveringSession -> {
                    CircularProgressIndicator()
                    Text(if (eligibility == AlphaEligibilityState.RecoveringSession) "正在恢复账号身份验证" else "正在验证账号 Alpha 资格",
                        style = MaterialTheme.typography.bodySmall)
                }
                AlphaEligibilityState.Eligible -> Text("当前账号已通过 Alpha 资格验证，换机登录后可恢复。",
                    style = MaterialTheme.typography.bodySmall)
                AlphaEligibilityState.Ineligible -> {
                    Text("当前账号尚未获得 Alpha 资格。认领邀请码后，资格将绑定到此账号。",
                        style = MaterialTheme.typography.bodySmall)
                    TextField(
                        value = invitationCode, onValueChange = { invitationCode = it },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        enabled = !busy, label = "邀请码",
                        useLabelAsPlaceholder = true,
                        cornerRadius = 16.dp,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    Button(
                        onClick = {
                            val submittedCode = invitationCode
                            updateViewModel.claimAlphaInvitation(submittedCode) {
                                if (invitationCode == submittedCode) invitationCode = ""
                            }
                        },
                        enabled = invitationCode.isNotBlank() && !busy && !state.isDownloading && state.retryAfterSeconds == 0L,
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                        cornerRadius = 14.dp,
                    ) {
                        Text(if (state.isClaimingInvitation) "正在认领…" else "认领 Alpha 资格",
                            style = MaterialTheme.typography.titleSmall)
                    }
                }
                AlphaEligibilityState.SignedOut -> Text("请先登录 CNB 账号，再恢复 Alpha 资格。",
                    style = MaterialTheme.typography.bodySmall)
                AlphaEligibilityState.ProfileRequired -> Text("账号身份验证缺少资料访问权限，请重新登录并授权。",
                    style = MaterialTheme.typography.bodySmall)
                AlphaEligibilityState.Unsupported -> Text("账号资格服务暂不支持此功能。可以稍后重试，或检查公开 Release 更新。",
                    style = MaterialTheme.typography.bodySmall)
                AlphaEligibilityState.Unavailable -> Text("暂时无法验证账号资格，请检查网络后重试。此状态不代表账号没有资格。",
                    style = MaterialTheme.typography.bodySmall)
                is AlphaEligibilityState.RateLimited -> Text("资格验证请求过于频繁，请等待冷却结束。",
                    style = MaterialTheme.typography.bodySmall)
                AlphaEligibilityState.NotRequired -> if (state.selectedChannel == "alpha") {
                    Text("Alpha 更新需要先登录并验证账号资格。",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            if (state.retryAfterSeconds > 0L) {
                Text("${state.retryAfterSeconds} 秒后可重试", color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall)
            }
            val canRetry = eligibility !in listOf(
                AlphaEligibilityState.Eligible, AlphaEligibilityState.SignedOut, AlphaEligibilityState.ProfileRequired,
                AlphaEligibilityState.Checking, AlphaEligibilityState.RecoveringSession,
            )
            if (state.isLoggedIn && canRetry) {
                TextButton(
                    onClick = { updateViewModel.retryAlphaEligibility(checkUpdateOnSuccess = state.selectedChannel == "alpha") },
                    enabled = !busy && !state.isDownloading && state.retryAfterSeconds == 0L,
                ) {
                    Text("重新验证账号资格", style = MaterialTheme.typography.labelMedium)
                }
            }
            if (eligibility != AlphaEligibilityState.Eligible) {
                TextButton(onClick = onSwitchAccount) {
                    Text(if (!state.isLoggedIn || eligibility == AlphaEligibilityState.SignedOut) "登录 CNB 账号" else "退出并切换账号",
                        style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}
