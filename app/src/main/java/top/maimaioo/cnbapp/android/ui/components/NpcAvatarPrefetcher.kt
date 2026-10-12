package top.maimaioo.cnbapp.android.ui.components

import android.content.Context
import coil.ImageLoader
import coil.request.CachePolicy
import coil.request.ErrorResult
import coil.request.ImageRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import top.maimaioo.cnbapp.android.data.model.NpcRepositoryEntry
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import java.util.ArrayDeque
import java.util.LinkedHashMap

private const val FAILED_AVATAR_RETRY_DELAY_MILLIS = 2 * 60 * 1_000L
private const val MAX_TRACKED_FAILED_AVATARS = 256
private const val MAX_TRACKED_PREFETCHED_AVATARS = 512
private const val MAX_NPC_AVATARS_TO_PREFETCH = 128
private const val NPC_AVATAR_REQUEST_INTERVAL_MILLIS = 250L
private const val NPC_AVATAR_RATE_LIMIT_COOLDOWN_MILLIS = 60 * 1_000L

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

internal fun buildCnbAvatarRequest(
    context: Context,
    url: String,
    cacheInMemory: Boolean = true,
): ImageRequest =
    ImageRequest.Builder(context)
        .data(url)
        .memoryCachePolicy(if (cacheInMemory) CachePolicy.ENABLED else CachePolicy.DISABLED)
        .diskCachePolicy(CachePolicy.ENABLED)
        .networkCachePolicy(CachePolicy.ENABLED)
        .build()

/** 返回角色选择器实际使用的头像地址；没有角色头像时预热仓库头像作为回退。 */
internal fun npcRoleAvatarUrls(entries: List<NpcRepositoryEntry>): List<String> = buildList {
    entries.forEach { entry ->
        if (entry.roles.isEmpty()) return@forEach
        val fallbackUrl = entry.avatarUsername?.let { cnbUserAvatarUrl(it) }
            ?: normalizeCnbImageUrl(entry.avatarUrl)
            ?: cnbLogoUrl(entry.avatarGroupPath ?: entry.path.substringBeforeLast('/'))
        entry.roles.forEach roleLoop@{ role ->
            add(normalizeCnbImageUrl(role.avatarUrl) ?: fallbackUrl ?: return@roleLoop)
        }
    }
}.distinct().take(MAX_NPC_AVATARS_TO_PREFETCH)

internal class NpcAvatarPrefetcher(
    private val context: Context,
    private val imageLoader: ImageLoader,
    private val scope: CoroutineScope,
) {
    private val lock = Any()
    private val pending = ArrayDeque<String>()
    private val queuedUrls = mutableSetOf<String>()
    private val prefetchedUrls = LinkedHashMap<String, Unit>()
    private var worker: Job? = null

    fun enqueue(urls: List<String>) {
        synchronized(lock) {
            urls.mapNotNull(::normalizeCnbImageUrl).forEach { url ->
                if (url in prefetchedUrls || url in queuedUrls || AvatarFailureBackoff.isBlocked(url)) {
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
                try {
                    if (AvatarFailureBackoff.isBlocked(url)) continue
                    NpcAvatarRequestThrottle.awaitRequestSlot()
                    if (AvatarFailureBackoff.isBlocked(url)) continue

                    val result = imageLoader.execute(buildCnbAvatarRequest(context, url, cacheInMemory = false))
                    if (result is ErrorResult) {
                        AvatarFailureBackoff.recordFailure(url)
                        val status = imageHttpStatus(result.throwable)
                        if (status == "429") NpcAvatarRequestThrottle.backoffAfterRateLimit()
                        AppDiagnostics.record(
                            "avatar",
                            "后台头像预取失败 来源=${imageReferenceSummary(url)} " +
                                "error=${result.throwable::class.java.simpleName} http=${status ?: "unknown"}",
                            DiagnosticLevel.WARN,
                        )
                    } else {
                        synchronized(lock) {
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
                    synchronized(lock) { queuedUrls.remove(url) }
                }
            }
        } finally {
            synchronized(lock) {
                worker = null
                if (pending.isNotEmpty()) worker = scope.launch(Dispatchers.IO) { drainQueue() }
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
