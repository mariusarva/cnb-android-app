package top.maimaioo.cnbapp.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import top.maimaioo.cnbapp.android.repository.AlphaEligibilityState
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel

/** Alpha 构建进入登录页前的资格门禁。 */
@Composable
fun AlphaAccessScreen(authViewModel: AuthViewModel) {
    val eligibility by authViewModel.alphaEligibility.collectAsState()
    val busy by authViewModel.alphaAccessBusy.collectAsState()
    val error by authViewModel.alphaAccessError.collectAsState()
    var invitationCode by remember { mutableStateOf("") }

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Alpha 测试资格", style = MaterialTheme.typography.headlineSmall)
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                "这是 Alpha 测试版本。请先输入有效的邀请码，验证通过后才能使用应用。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(24.dp))

            when (eligibility) {
                AlphaEligibilityState.NotChecked,
                AlphaEligibilityState.Checking -> {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("正在验证 Alpha 资格")
                }
                AlphaEligibilityState.Ineligible,
                AlphaEligibilityState.Unavailable,
                is AlphaEligibilityState.RateLimited -> {
                    OutlinedTextField(
                        value = invitationCode,
                        onValueChange = { invitationCode = it },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy,
                        singleLine = true,
                        label = { Text("Alpha 邀请码") },
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = { authViewModel.submitAlphaInvitation(invitationCode) },
                        enabled = invitationCode.isNotBlank() && !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (busy) "正在验证" else "验证并继续")
                    }
                    if (eligibility != AlphaEligibilityState.Ineligible) {
                        TextButton(
                            onClick = authViewModel::retryAlphaEligibility,
                            enabled = !busy,
                        ) {
                            Text("重新验证已保存资格")
                        }
                    }
                }
                AlphaEligibilityState.Eligible -> {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("资格已验证，正在进入登录页")
                }
                AlphaEligibilityState.NotRequired -> Unit
            }

            error?.let {
                Spacer(modifier = Modifier.height(16.dp))
                Text(it, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
