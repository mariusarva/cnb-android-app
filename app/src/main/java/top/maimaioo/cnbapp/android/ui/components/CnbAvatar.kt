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
import coil.request.CachePolicy
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import java.net.URLEncoder
import java.util.LinkedHashMap

private const val CNB_WEB_BASE_URL = "https://cnb.cool"
private const val FAILED_AVATAR_RETRY_DELAY_MILLIS = 2 * 60 * 1_000L
private const val MAX_TRACKED_FAILED_AVATARS = 256
private const val NPC_AVATAR_REQUEST_INTERVAL_MILLIS = 500L
private const val NPC_AVATAR_RATE_LIMIT_COOLDOWN_MILLIS = 60 * 1_000L

private object AvatarFailureBackoff {
    private val retryAfterByUrl = LinkedHashMap<String, Long>()

    @Synchronized
    fun isBlocked(url: String): Boolean {
        val now = System.nanoTime() / 1_000_000L
        val retryAt = retryAfterByUrl[url] ?: return false
        if (retryAt <= now) {
            retryAfterByUrl.remove(url)
            return false
        }
        return true
    }

    @Synchronized
    fun recordFailure(url: String) {
        val now = System.nanoTime() / 1_000_000L
        retryAfterByUrl[url] = now + FAILED_AVATAR_RETRY_DELAY_MILLIS
        while (retryAfterByUrl.size > MAX_TRACKED_FAILED_AVATARS) {
            retryAfterByUrl.remove(retryAfterByUrl.keys.first())
        }
    }
}

/** NPC 仓库角色头像可能连续出现，限制请求启动频率并在遇到 429 后暂缓后续请求。 */
private object NpcAvatarRequestThrottle {
    private val mutex = Mutex()
    private val stateLock = Any()
    private var nextRequestAtMillis = 0L
    private var rateLimitUntilMillis = 0L

    suspend fun awaitRequestSlot() {
        mutex.withLock {
            while (true) {
                val nextAllowedAt = synchronized(stateLock) {
                    maxOf(nextRequestAtMillis, rateLimitUntilMillis)
                }
                val waitMillis = (nextAllowedAt - monotonicMillis()).coerceAtLeast(0)
                if (waitMillis > 0) {
                    delay(waitMillis)
                } else {
                    synchronized(stateLock) {
                        nextRequestAtMillis = monotonicMillis() + NPC_AVATAR_REQUEST_INTERVAL_MILLIS
                    }
                    return@withLock
                }
            }
        }
    }

    fun backoffAfterRateLimit() {
        synchronized(stateLock) {
            rateLimitUntilMillis = maxOf(
                rateLimitUntilMillis,
                monotonicMillis() + NPC_AVATAR_RATE_LIMIT_COOLDOWN_MILLIS,
            )
            nextRequestAtMillis = maxOf(nextRequestAtMillis, rateLimitUntilMillis)
        }
    }

    private fun monotonicMillis(): Long = System.nanoTime() / 1_000_000L
}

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
    var useFallback by remember(explicitModel, fallbackModel) {
        mutableStateOf(explicitModel?.let(AvatarFailureBackoff::isBlocked) == true)
    }
    val model = if (!useFallback) explicitModel ?: fallbackModel else fallbackModel
    val requestBlocked = remember(model) { model?.let(AvatarFailureBackoff::isBlocked) == true }
    val shouldThrottleRequest = throttleNetworkRequests && model != null && model == explicitModel
    var requestReady by remember(model, shouldThrottleRequest) {
        mutableStateOf(!shouldThrottleRequest)
    }
    val request = remember(model, context) {
        model?.let {
            ImageRequest.Builder(context)
                .data(it)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .networkCachePolicy(CachePolicy.ENABLED)
                .build()
        }
    }

    LaunchedEffect(model, requestBlocked, shouldThrottleRequest) {
        if (model != null && !requestBlocked) {
            if (shouldThrottleRequest) NpcAvatarRequestThrottle.awaitRequestSlot()
            requestReady = true
            AppDiagnostics.record("avatar", "开始加载头像 来源=${imageReferenceSummary(model)}")
        } else if (model != null) {
            AppDiagnostics.record("avatar", "头像处于短时失败退避，跳过重复请求 来源=${imageReferenceSummary(model)}")
        }
    }

    if (model == null || requestBlocked || !requestReady) {
        AvatarPlaceholder(displayName, modifier)
    } else {
        SubcomposeAsyncImage(
            model = requireNotNull(request),
            contentDescription = if (displayName.isBlank()) "头像" else "${displayName}头像",
            modifier = modifier.clip(CircleShape),
            contentScale = ContentScale.Crop,
            onSuccess = { state ->
                AppDiagnostics.record("avatar", "头像加载成功 来源=${state.result.dataSource}")
            },
            onError = { error ->
                model?.let(AvatarFailureBackoff::recordFailure)
                val status = Regex("\\bHTTP\\s+(\\d{3})\\b", RegexOption.IGNORE_CASE)
                    .find(error.result.throwable.message.orEmpty())
                    ?.groupValues
                    ?.getOrNull(1)
                if (status == "429" && shouldThrottleRequest) {
                    NpcAvatarRequestThrottle.backoffAfterRateLimit()
                }
                AppDiagnostics.record(
                    "avatar",
                    "图片加载失败 来源=${model?.let(::imageReferenceSummary) ?: "unknown"} " +
                        "error=${error.result.throwable::class.java.simpleName} http=${status ?: "unknown"}",
                    DiagnosticLevel.WARN,
                )
                if (!useFallback && explicitModel != null) {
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
