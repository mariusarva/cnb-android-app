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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import coil.imageLoader
import kotlinx.coroutines.delay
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
    throttleNetworkRequests: Boolean = false,
) {
    val context = LocalContext.current
    val explicitModel = remember(avatarUrl) { normalizeCnbImageUrl(avatarUrl) }
    val fallbackModel = remember(identityPath, logoSize, useLogoFallback) {
        if (useLogoFallback) cnbLogoUrl(identityPath, logoSize) else null
    }
    var useFallback by remember(explicitModel, fallbackModel, throttleNetworkRequests) {
        mutableStateOf(!throttleNetworkRequests && explicitModel?.let(AvatarFailureBackoff::isBlocked) == true)
    }
    val model = if (!useFallback) explicitModel ?: fallbackModel else fallbackModel
    val shouldThrottleRequest = throttleNetworkRequests && model != null
    var requestReady by remember(model, shouldThrottleRequest) {
        mutableStateOf(false)
    }
    var cacheHit by remember(model) { mutableStateOf(false) }
    var retryAttempt by remember(model) { mutableStateOf(0) }
    val request = remember(model, context, cacheHit) {
        model?.let { buildCnbAvatarRequest(context, it, allowNetwork = !cacheHit) }
    }

    LaunchedEffect(model, shouldThrottleRequest, retryAttempt) {
        if (model == null) return@LaunchedEffect
        requestReady = false
        while (true) {
            if (shouldThrottleRequest || AvatarFailureBackoff.isBlocked(model)) {
                cacheHit = warmCnbAvatarFromCache(context, context.imageLoader, model)
                if (cacheHit) break
            }
            val retryDelay = AvatarFailureBackoff.retryDelayMillis(model)
            if (retryDelay > 0) {
                delay(retryDelay)
                continue
            }
            if (shouldThrottleRequest) {
                NpcAvatarRequestThrottle.awaitRequestSlot()
                // 等待期间后台预取可能已完成；读取缓存可以避免重复网络请求。
                cacheHit = warmCnbAvatarFromCache(context, context.imageLoader, model)
                if (!cacheHit && AvatarFailureBackoff.isBlocked(model)) continue
            }
            break
        }
        requestReady = true
        AppDiagnostics.record("avatar", "开始加载头像 来源=${imageReferenceSummary(model)} cache=$cacheHit")
    }

    if (model == null || !requestReady) {
        AvatarPlaceholder(displayName, modifier)
    } else {
        SubcomposeAsyncImage(
            model = requireNotNull(request),
            contentDescription = if (displayName.isBlank()) "头像" else "${displayName}头像",
            modifier = modifier.clip(CircleShape),
            contentScale = ContentScale.Crop,
            onSuccess = { state ->
                model?.let(AvatarFailureBackoff::clearFailure)
                AppDiagnostics.record("avatar", "头像加载成功 来源=${state.result.dataSource}")
            },
            onError = { error ->
                model?.let(AvatarFailureBackoff::recordFailure)
                val status = imageHttpStatus(error.result.throwable)
                if (status == "429" && shouldThrottleRequest) {
                    NpcAvatarRequestThrottle.backoffAfterRateLimit()
                }
                AppDiagnostics.record(
                    "avatar",
                    "图片加载失败 来源=${model?.let(::imageReferenceSummary) ?: "unknown"} " +
                        "error=${error.result.throwable::class.java.simpleName} http=${status ?: "unknown"}",
                    DiagnosticLevel.WARN,
                )
                if (status == "429" && shouldThrottleRequest && retryAttempt < 2) {
                    retryAttempt++
                } else if (!useFallback && explicitModel != null) {
                    useFallback = true
                }
            },
            loading = { AvatarPlaceholder(displayName, Modifier.fillMaxSize()) },
            error = { AvatarPlaceholder(displayName, Modifier.fillMaxSize()) },
        )
    }
}

internal fun imageReferenceSummary(value: String): String =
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
