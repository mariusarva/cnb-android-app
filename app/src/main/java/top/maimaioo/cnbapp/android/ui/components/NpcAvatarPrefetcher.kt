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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.maimaioo.cnbapp.android.data.model.NpcRepositoryEntry
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticResult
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
    cacheKey: String = url,
): ImageRequest =
    ImageRequest.Builder(context)
        .data(url)
        // 预取和可见头像使用相同尺寸、缓存键，避免打开候选后再次解码大图。
        .size(AVATAR_CACHE_SIZE_PX)
        .memoryCacheKey(cacheKey)
        .diskCacheKey(cacheKey)
        .memoryCachePolicy(CachePolicy.ENABLED)
        .diskCachePolicy(CachePolicy.ENABLED)
        .networkCachePolicy(if (allowNetwork) CachePolicy.ENABLED else CachePolicy.DISABLED)
        .build()

/** 只读内存/磁盘缓存；成功命中无需等待网络限频，即使服务端此前返回过 429。 */
internal suspend fun warmCnbAvatarFromCache(
    context: Context,
    imageLoader: ImageLoader,
    url: String,
    cacheKey: String = url,
): SuccessResult? {
    val result = imageLoader.execute(buildCnbAvatarRequest(context, url, allowNetwork = false, cacheKey = cacheKey))
    if (result !is SuccessResult) return null
    AvatarFailureBackoff.clearFailure(url)
    return result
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
    private val cachePolicy: NpcAvatarCachePolicy,
) {
    private val lock = Any()
    private val pending = ArrayDeque<String>()
    private val queuedUrls = mutableSetOf<String>()
    private val prefetchedUrls = LinkedHashMap<String, Unit>()
    private val rateLimitRetryAttempts = LinkedHashMap<String, Int>()
    private var worker: Job? = null
    private var generation = 0L
    private var sessionScope = newSessionScope()

    private fun newSessionScope() = CoroutineScope(
        scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]),
    )

    /** 连同限流延迟重试一起取消，退出后不能重新启动旧账号的预取队列。 */
    fun stop() = synchronized(lock) {
        ++generation
        sessionScope.cancel()
        sessionScope = newSessionScope()
        worker = null
        pending.clear()
        queuedUrls.clear()
        rateLimitRetryAttempts.clear()
    }

    fun enqueue(urls: List<String>, expectedGeneration: Long? = null) {
        synchronized(lock) {
            if (expectedGeneration != null && expectedGeneration != generation) return
            urls.mapNotNull(::normalizeCnbImageUrl).forEach { url ->
                if (cachePolicy.keyFor(url) in prefetchedUrls || url in queuedUrls) {
                    return@forEach
                }
                queuedUrls += url
                pending.addLast(url)
            }
            if (worker?.isActive != true && pending.isNotEmpty()) {
                val requestGeneration = generation
                worker = sessionScope.launch(Dispatchers.IO) { drainQueue(requestGeneration) }
            }
        }
    }

    private suspend fun drainQueue(requestGeneration: Long) {
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                val url = synchronized(lock) {
                    if (requestGeneration == generation) pending.pollFirst() else null
                } ?: return
                val cacheKey = cachePolicy.keyFor(url)
                var deferred = false
                try {
                    var cachedResult = warmCnbAvatarFromCache(context, imageLoader, url, cacheKey)
                    if (cachedResult == null) {
                        val retryDelay = AvatarFailureBackoff.retryDelayMillis(url)
                        if (retryDelay > 0L) {
                            deferred = deferUrl(url, retryDelay, requestGeneration)
                            continue
                        }
                        NpcAvatarRequestThrottle.awaitRequestSlot()
                        // 等待期间可见头像可能已加载成功，避免再次请求相同图片。
                        cachedResult = warmCnbAvatarFromCache(context, imageLoader, url, cacheKey)
                        if (cachedResult == null && AvatarFailureBackoff.isBlocked(url)) {
                            deferred = deferUrl(url, AvatarFailureBackoff.retryDelayMillis(url), requestGeneration)
                            continue
                        }
                    }

                    val result = cachedResult ?: imageLoader.execute(
                        buildCnbAvatarRequest(context, url, cacheKey = cacheKey),
                    )
                    currentCoroutineContext().ensureActive()
                    if (result is ErrorResult) {
                        AvatarFailureBackoff.recordFailure(url)
                        val status = imageHttpStatus(result.throwable)
                        if (status == "429") {
                            NpcAvatarRequestThrottle.backoffAfterRateLimit()
                            deferred = scheduleRateLimitRetry(url, requestGeneration)
                        }
                        AppDiagnostics.record(
                            "avatar",
                            "后台头像预取失败 来源=${imageReferenceSummary(url)} " +
                                "error=${result.throwable::class.java.simpleName} http=${status ?: "unknown"}",
                            DiagnosticLevel.WARN,
                            result = DiagnosticResult.FAILURE,
                            error = result.throwable,
                        )
                    } else {
                        AvatarFailureBackoff.clearFailure(url)
                        val success = result as SuccessResult
                        synchronized(lock) {
                            if (requestGeneration != generation) throw CancellationException("旧头像预取已取消")
                            cachePolicy.recordSuccess(url, cacheKey, success.dataSource == coil.decode.DataSource.NETWORK)
                        }
                        AppDiagnostics.record(
                            "avatar",
                            "后台头像预取成功 来源=${imageReferenceSummary(url)} cache=${cachedResult != null} " +
                                "cache_source=${success.dataSource.name.lowercase(java.util.Locale.ROOT)}",
                            result = DiagnosticResult.SUCCESS,
                        )
                        synchronized(lock) {
                            if (requestGeneration != generation) throw CancellationException("旧头像预取已取消")
                            rateLimitRetryAttempts.remove(url)
                            prefetchedUrls[cacheKey] = Unit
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
                        result = DiagnosticResult.FAILURE,
                        error = error,
                    )
                } finally {
                    if (!deferred) {
                        synchronized(lock) {
                            if (requestGeneration == generation) queuedUrls.remove(url)
                        }
                        // 目录在请求途中变更时补取新版本；旧响应只写入自己的缓存键。
                        if (cacheKey != cachePolicy.keyFor(url)) enqueue(listOf(url), requestGeneration)
                    }
                }
            }
        } finally {
            synchronized(lock) {
                if (requestGeneration == generation) {
                    worker = null
                    if (pending.isNotEmpty()) {
                        worker = sessionScope.launch(Dispatchers.IO) { drainQueue(requestGeneration) }
                    }
                }
            }
        }
    }

    /** 429 最多补两次后台请求，延迟任务保留去重标记，不阻塞其他缓存读取。 */
    private fun scheduleRateLimitRetry(url: String, requestGeneration: Long): Boolean {
        synchronized(lock) {
            if (requestGeneration != generation) return false
            val attempts = rateLimitRetryAttempts[url] ?: 0
            if (attempts >= 2) return false
            rateLimitRetryAttempts[url] = attempts + 1
            while (rateLimitRetryAttempts.size > MAX_TRACKED_FAILED_AVATARS) {
                rateLimitRetryAttempts.remove(rateLimitRetryAttempts.keys.first())
            }
        }
        return deferUrl(url, maxOf(
            AvatarFailureBackoff.retryDelayMillis(url),
            NpcAvatarRequestThrottle.requestDelayMillis(),
        ), requestGeneration)
    }

    private fun deferUrl(url: String, waitMillis: Long, requestGeneration: Long): Boolean = synchronized(lock) {
        if (requestGeneration != generation) return@synchronized false
        sessionScope.launch(Dispatchers.IO) {
            delay(waitMillis.coerceAtLeast(1L))
            synchronized(lock) {
                if (requestGeneration != generation) return@synchronized
                pending.addLast(url)
                if (worker?.isActive != true) {
                    worker = sessionScope.launch(Dispatchers.IO) { drainQueue(requestGeneration) }
                }
            }
        }
        true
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
