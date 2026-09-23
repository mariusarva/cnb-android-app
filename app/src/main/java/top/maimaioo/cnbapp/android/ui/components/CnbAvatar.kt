package top.maimaioo.cnbapp.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import java.net.URLEncoder

private const val CNB_WEB_BASE_URL = "https://cnb.cool"

/** 生成 CNB 当前使用的用户/组织 Logo 地址。 */
fun cnbLogoUrl(path: String?, size: String = "l"): String? {
    val normalizedPath = path?.trim()?.trim('/')?.takeIf(String::isNotBlank) ?: return null
    return "$CNB_WEB_BASE_URL/$normalizedPath/-/logos/$size"
}

/** 生成 CNB 用户头像地址。用户头像与组织 Logo 使用不同路由。 */
fun cnbUserAvatarUrl(username: String?, size: String = "l"): String? {
    val normalizedUsername = username?.trim()?.takeIf(String::isNotBlank) ?: return null
    val encodedUsername = URLEncoder.encode(normalizedUsername, "UTF-8").replace("+", "%20")
    return "$CNB_WEB_BASE_URL/users/$encodedUsername/avatar/$size"
}

/** 将 API 返回的绝对、协议相对或站内相对地址统一为可加载的 URL。 */
fun normalizeCnbImageUrl(value: String?): String? {
    val normalized = value?.trim()?.takeIf(String::isNotBlank) ?: return null
    return when {
        normalized.startsWith("//") -> "https:$normalized"
        normalized.startsWith("/") -> "$CNB_WEB_BASE_URL$normalized"
        normalized.startsWith("http://") || normalized.startsWith("https://") -> normalized
        else -> "$CNB_WEB_BASE_URL/${normalized.trimStart('/')}"
    }
}

/** 加载头像；API 没有头像或图片请求失败时使用 CNB Logo 和首字母兜底。 */
@Composable
fun CnbAvatar(
    avatarUrl: String?,
    identityPath: String?,
    displayName: String,
    modifier: Modifier = Modifier.size(48.dp),
    logoSize: String = "l",
    useLogoFallback: Boolean = true,
) {
    val explicitModel = remember(avatarUrl) { normalizeCnbImageUrl(avatarUrl) }
    val fallbackModel = remember(identityPath, logoSize, useLogoFallback) {
        if (useLogoFallback) cnbLogoUrl(identityPath, logoSize) else null
    }
    var useFallback by remember(explicitModel, fallbackModel) { mutableStateOf(false) }
    val model = if (!useFallback) explicitModel ?: fallbackModel else fallbackModel

    LaunchedEffect(model) {
        if (model != null) {
            AppDiagnostics.record("avatar", "开始加载头像来源=${imageReferenceSummary(model)}")
        }
    }

    if (model == null) {
        AvatarPlaceholder(displayName, modifier)
    } else {
        SubcomposeAsyncImage(
            model = model,
            contentDescription = if (displayName.isBlank()) "头像" else "${displayName}头像",
            modifier = modifier.clip(CircleShape),
            contentScale = ContentScale.Crop,
            onLoading = {
                AppDiagnostics.record("avatar", "头像请求进行中")
            },
            onSuccess = {
                AppDiagnostics.record("avatar", "头像加载成功")
            },
            onError = { error ->
                AppDiagnostics.record(
                    "avatar",
                    "图片加载失败 error=${error.result.throwable::class.java.simpleName}",
                    DiagnosticLevel.WARN,
                )
                if (!useFallback && explicitModel != null && fallbackModel != null) {
                    useFallback = true
                }
            },
            loading = { AvatarPlaceholder(displayName, Modifier.fillMaxSize()) },
            error = { AvatarPlaceholder(displayName, Modifier.fillMaxSize()) },
        )
    }
}

private fun imageReferenceSummary(value: String): String =
    value.substringBefore('?').substringAfter("https://").substringAfter("http://")

@Composable
private fun AvatarPlaceholder(displayName: String, modifier: Modifier) {
    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = displayName.trim().firstOrNull()?.uppercase() ?: "?",
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            fontWeight = FontWeight.Bold,
        )
    }
}
