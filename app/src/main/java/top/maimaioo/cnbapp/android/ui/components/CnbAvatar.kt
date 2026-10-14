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
import androidx.compose.runtime.collectAsState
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
import coil.decode.DataSource
import coil.imageLoader
import kotlinx.coroutines.delay
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticResult
import java.net.URI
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
    val npcApp = (context.applicationContext as? CNBApplication).takeIf { throttleNetworkRequests }
    val imageLoader = npcApp?.npcAvatarImageLoader ?: context.imageLoader
    val cacheKeys = npcApp?.npcAvatarCachePolicy?.keys?.collectAsState()?.value
    val explicitModel = remember(avatarUrl) { normalizeCnbImageUrl(avatarUrl) }
    val explicitCacheKey = explicitModel?.let { cacheKeys?.get(it) ?: it }
    val fallbackModel = remember(identityPath, logoSize, useLogoFallback) {
        if (useLogoFallback) cnbLogoUrl(identityPath, logoSize) else null
    }
    var useFallback by remember(explicitModel, fallbackModel, throttleNetworkRequests, explicitCacheKey) {
        mutableStateOf(!throttleNetworkRequests && explicitModel?.let(AvatarFailureBackoff::isBlocked) == true)
    }
    val model = if (!useFallback) explicitModel ?: fallbackModel else fallbackModel
    val cacheKey = model?.let { cacheKeys?.get(it) ?: it }
    val shouldThrottleRequest = throttleNetworkRequests && model != null
    var requestReady by remember(model, shouldThrottleRequest, cacheKey) {
        mutableStateOf(false)
    }
    var cacheHit by remember(model, cacheKey) { mutableStateOf(false) }
    var cachedDataSource by remember(model, cacheKey) { mutableStateOf<DataSource?>(null) }
    var retryAttempt by remember(model, cacheKey) { mutableStateOf(0) }
    val request = remember(model, context, cacheHit, cacheKey) {
        model?.let {
            buildCnbAvatarRequest(context, it, allowNetwork = !cacheHit, cacheKey = requireNotNull(cacheKey))
        }
    }

    LaunchedEffect(model, shouldThrottleRequest, retryAttempt, imageLoader, cacheKey) {
        if (model == null) return@LaunchedEffect
        requestReady = false
        while (true) {
            if (shouldThrottleRequest || AvatarFailureBackoff.isBlocked(model)) {
                val cached = warmCnbAvatarFromCache(context, imageLoader, model, requireNotNull(cacheKey))
                cacheHit = cached != null
                cachedDataSource = cached?.dataSource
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
                val cached = warmCnbAvatarFromCache(context, imageLoader, model, requireNotNull(cacheKey))
                cacheHit = cached != null
                cachedDataSource = cached?.dataSource
                if (!cacheHit && AvatarFailureBackoff.isBlocked(model)) continue
            }
            break
        }
        requestReady = true
        AppDiagnostics.record(
            "avatar",
            "开始加载头像 来源=${imageReferenceSummary(model)} cache=$cacheHit",
            result = DiagnosticResult.START,
        )
    }

    if (model == null || !requestReady) {
        AvatarPlaceholder(displayName, modifier)
    } else {
        SubcomposeAsyncImage(
            model = requireNotNull(request),
            imageLoader = imageLoader,
            contentDescription = if (displayName.isBlank()) "头像" else "${displayName}头像",
            modifier = modifier.clip(CircleShape),
            contentScale = ContentScale.Crop,
            onSuccess = { state ->
                model?.let(AvatarFailureBackoff::clearFailure)
                if (model != null && cacheKey != null) {
                    npcApp?.npcAvatarCachePolicy?.recordSuccess(
                        model,
                        cacheKey,
                        state.result.dataSource == DataSource.NETWORK,
                    )
                }
                AppDiagnostics.record(
                    "avatar",
                    "头像加载成功 来源=${model?.let(::imageReferenceSummary) ?: "unknown"} " +
                        "cache_source=${(cachedDataSource ?: state.result.dataSource).name.lowercase(java.util.Locale.ROOT)}",
                    result = DiagnosticResult.SUCCESS,
                )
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
                    result = DiagnosticResult.FAILURE,
                    error = error.result.throwable,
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

internal fun imageReferenceSummary(value: String): String = runCatching {
    val uri = URI(value)
    val host = uri.host ?: return@runCatching "invalid-url"
    host + uri.rawPath.orEmpty()
}.getOrDefault("invalid-url")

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
