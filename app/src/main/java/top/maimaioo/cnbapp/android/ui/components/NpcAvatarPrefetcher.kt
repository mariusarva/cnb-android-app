package top.maimaioo.cnbapp.android.ui.components

import android.content.Context
import coil.ImageLoader
import coil.request.CachePolicy
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.maimaioo.cnbapp.android.data.model.NpcRepositoryEntry
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import java.util.ArrayDeque
import java.util.LinkedHashMap

private const val FAILED_AVATAR_RETRY_DELAY_MILLIS = 2 * 60 * 1_000L
private const val MAX_TRACKED_FAILED_AVATARS = 256
private const val MAX_TRACKED_PREFETCHED_AVATARS = 512
private const val NPC_AVATAR_REQUEST_INTERVAL_MILLIS = 250L
private const val NPC_AVATAR_RATE_LIMIT_COOLDOWN_MILLIS = 60 * 1_000L
private const val AVATAR_CACHE_SIZE_PX = 256

internal object AvatarFailureBackoff {
    private val retryAfterByUrl = LinkedHashMap<String, Long>()

    @Synchronized
    fun isBlocked(url: String): Boolean {
        val now = monotonicMillis()
        val retryAt = retryAfterByUrl[url] ?: return false
        if (retryAt <= now) {
            retryAfterByUrl.remove(url)
            return false
        }
        return true
    }

    @Synchronized
    fun retryDelayMillis(url: String): Long =
        ((retryAfterByUrl[url] ?: 0L) - monotonicMillis()).coerceAtLeast(0)

    @Synchronized
    fun clearFailure(url: String) {
        retryAfterByUrl.remove(url)
    }

    @Synchronized
    fun recordFailure(url: String) {
        retryAfterByUrl[url] = monotonicMillis() + FAILED_AVATAR_RETRY_DELAY_MILLIS
        while (retryAfterByUrl.size > MAX_TRACKED_FAILED_AVATARS) {
            retryAfterByUrl.remove(retryAfterByUrl.keys.first())
        }
    }

    private fun monotonicMillis(): Long = System.nanoTime() / 1_000_000L
}

/** NPC 角色头像串行预取，和可见头像共用请求间隔与 429 冷却。 */
internal object NpcAvatarRequestThrottle {
    private val stateLock = Any()
    private var nextRequestAtMillis = 0L
    private var rateLimitUntilMillis = 0L

    suspend fun awaitRequestSlot() {
        while (!tryAcquireRequestSlot()) {
            delay(requestDelayMillis().coerceAtLeast(1L))
        }
    }

    /** 原子领取请求槽位；后台队列未领到时可先处理其他已缓存头像。 */
    fun tryAcquireRequestSlot(): Boolean = synchronized(stateLock) {
        val now = monotonicMillis()
        if (now < maxOf(nextRequestAtMillis, rateLimitUntilMillis)) return@synchronized false
        nextRequestAtMillis = now + NPC_AVATAR_REQUEST_INTERVAL_MILLIS
        true
    }

    fun requestDelayMillis(): Long = synchronized(stateLock) {
        (maxOf(nextRequestAtMillis, rateLimitUntilMillis) - monotonicMillis()).coerceAtLeast(0L)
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

internal fun buildCnbAvatarRequest(
    context: Context,
    url: String,
    allowNetwork: Boolean = true,
): ImageRequest =
    ImageRequest.Builder(context)
        .data(url)
        // 预取和可见头像使用相同尺寸、缓存键，避免打开候选后再次解码大图。
        .size(AVATAR_CACHE_SIZE_PX)
        .memoryCacheKey(url)
        .diskCacheKey(url)
        .memoryCachePolicy(CachePolicy.ENABLED)
        .diskCachePolicy(CachePolicy.ENABLED)
        .networkCachePolicy(if (allowNetwork) CachePolicy.ENABLED else CachePolicy.DISABLED)
        .build()

/** 只读内存/磁盘缓存；成功命中无需等待网络限频，即使服务端此前返回过 429。 */
internal suspend fun warmCnbAvatarFromCache(context: Context, imageLoader: ImageLoader, url: String): Boolean {
    val result = imageLoader.execute(buildCnbAvatarRequest(context, url, allowNetwork = false))
    if (result !is SuccessResult) return false
    AvatarFailureBackoff.clearFailure(url)
    return true
}

/** 返回角色选择器实际使用的头像地址；没有角色头像时预热仓库头像作为回退。 */
internal fun npcRoleAvatarUrls(entries: List<NpcRepositoryEntry>): List<String> = buildList {
    entries.forEach { entry ->
        val fallbackUrl = normalizeCnbImageUrl(entry.avatarUrl)
            ?: entry.avatarUsername?.let { cnbUserAvatarUrl(it) }
            ?: cnbLogoUrl(entry.avatarGroupPath ?: entry.path.substringBeforeLast('/'))
        if (entry.roles.isEmpty() && entry.path.equals("npc/CodeBuddy", ignoreCase = true)) {
            fallbackUrl?.let(::add)
        }
        entry.roles.forEach roleLoop@{ role ->
            add(normalizeCnbImageUrl(role.avatarUrl) ?: fallbackUrl ?: return@roleLoop)
        }
    }
}.distinct()

internal class NpcAvatarPrefetcher(
    private val context: Context,
    private val imageLoader: ImageLoader,
    private val scope: CoroutineScope,
) {
    private val lock = Any()
    private val pending = ArrayDeque<String>()
    private val queuedUrls = mutableSetOf<String>()
    private val prefetchedUrls = LinkedHashMap<String, Unit>()
    private val rateLimitRetryAttempts = LinkedHashMap<String, Int>()
    private var worker: Job? = null

    fun enqueue(urls: List<String>) {
        synchronized(lock) {
            urls.mapNotNull(::normalizeCnbImageUrl).forEach { url ->
                if (url in prefetchedUrls || url in queuedUrls) {
                    return@forEach
                }
                queuedUrls += url
                pending.addLast(url)
            }
            if (worker?.isActive != true && pending.isNotEmpty()) {
                worker = scope.launch(Dispatchers.IO) { drainQueue() }
            }
        }
    }

    private suspend fun drainQueue() {
        try {
            while (true) {
                val url = synchronized(lock) { pending.pollFirst() } ?: return
                var deferred = false
                try {
                    var cacheHit = warmCnbAvatarFromCache(context, imageLoader, url)
                    if (!cacheHit) {
                        val retryDelay = AvatarFailureBackoff.retryDelayMillis(url)
                        if (retryDelay > 0L) {
                            deferUrl(url, retryDelay)
                            deferred = true
                            continue
                        }
                        NpcAvatarRequestThrottle.awaitRequestSlot()
                        // 等待期间可见头像可能已加载成功，避免再次请求相同图片。
                        cacheHit = warmCnbAvatarFromCache(context, imageLoader, url)
                        if (!cacheHit && AvatarFailureBackoff.isBlocked(url)) {
                            deferUrl(url, AvatarFailureBackoff.retryDelayMillis(url))
                            deferred = true
                            continue
                        }
                    }

                    val result = imageLoader.execute(buildCnbAvatarRequest(context, url, allowNetwork = !cacheHit))
                    if (result is ErrorResult) {
                        AvatarFailureBackoff.recordFailure(url)
                        val status = imageHttpStatus(result.throwable)
                        if (status == "429") {
                            NpcAvatarRequestThrottle.backoffAfterRateLimit()
                            deferred = scheduleRateLimitRetry(url)
                        }
                        AppDiagnostics.record(
                            "avatar",
                            "后台头像预取失败 来源=${imageReferenceSummary(url)} " +
                                "error=${result.throwable::class.java.simpleName} http=${status ?: "unknown"}",
                            DiagnosticLevel.WARN,
                        )
                    } else {
                        AvatarFailureBackoff.clearFailure(url)
                        AppDiagnostics.record("avatar", "后台头像预取成功 来源=${imageReferenceSummary(url)} cache=$cacheHit")
                        synchronized(lock) {
                            rateLimitRetryAttempts.remove(url)
                            prefetchedUrls[url] = Unit
                            while (prefetchedUrls.size > MAX_TRACKED_PREFETCHED_AVATARS) {
                                prefetchedUrls.remove(prefetchedUrls.keys.first())
                            }
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    AvatarFailureBackoff.recordFailure(url)
                    AppDiagnostics.record(
                        "avatar",
                        "后台头像预取失败 来源=${imageReferenceSummary(url)} error=${error::class.java.simpleName}",
                        DiagnosticLevel.WARN,
                    )
                } finally {
                    if (!deferred) synchronized(lock) { queuedUrls.remove(url) }
                }
            }
        } finally {
            synchronized(lock) {
                worker = null
                if (pending.isNotEmpty()) worker = scope.launch(Dispatchers.IO) { drainQueue() }
            }
        }
    }

    /** 429 最多补两次后台请求，延迟任务保留去重标记，不阻塞其他缓存读取。 */
    private fun scheduleRateLimitRetry(url: String): Boolean {
        synchronized(lock) {
            val attempts = rateLimitRetryAttempts[url] ?: 0
            if (attempts >= 2) return false
            rateLimitRetryAttempts[url] = attempts + 1
            while (rateLimitRetryAttempts.size > MAX_TRACKED_FAILED_AVATARS) {
                rateLimitRetryAttempts.remove(rateLimitRetryAttempts.keys.first())
            }
        }
        deferUrl(url, maxOf(
            AvatarFailureBackoff.retryDelayMillis(url),
            NpcAvatarRequestThrottle.requestDelayMillis(),
        ))
        return true
    }

    private fun deferUrl(url: String, waitMillis: Long) {
        scope.launch(Dispatchers.IO) {
            delay(waitMillis.coerceAtLeast(1L))
            synchronized(lock) {
                pending.addLast(url)
                if (worker?.isActive != true) worker = scope.launch(Dispatchers.IO) { drainQueue() }
            }
        }
    }
}

internal fun imageHttpStatus(throwable: Throwable): String? {
    val statusPattern = Regex("\\bHTTP\\s+(\\d{3})\\b", RegexOption.IGNORE_CASE)
    var current: Throwable? = throwable
    while (current != null) {
        statusPattern.find(current.message.orEmpty())?.groupValues?.getOrNull(1)?.let { return it }
        current = current.cause
    }
    return null
}
