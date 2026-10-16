package top.maimaioo.cnbapp.android.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import retrofit2.HttpException
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticResult

/** 成功结果按键限量缓存：有效期内复用，保留期内可先展示旧值；刷新失败不覆盖旧值。 */
internal class KeyedCachedRequest<K : Any, V>(
    maxEntries: Int,
    private val freshNanos: Long,
    private val retentionNanos: Long = 60 * 60_000_000_000L,
    private val nowNanos: () -> Long = System::nanoTime,
    private val cacheable: (V) -> Boolean = { true },
    private val store: RequestCacheStore<K, V>? = null,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val diagnosticCategory: String = "pr-cache",
) {
    private data class Snapshot<V>(val value: V, val fetchedAtNanos: Long)
    private data class RequestKey<K>(val generation: Long, val key: K)
    private val cache = BoundedExpiringCache<K, Snapshot<V>>(maxEntries, nowNanos)
    private val requests = SingleFlight<RequestKey<K>, V>()
    private val storageLock = Any()
    private var restored = false

    fun peek(key: K): V? = cache.get(key)?.value
    fun snapshot(): Map<K, V> = cache.snapshot().mapValues { it.value.value }
    fun generation(): Long = cache.generation()
    fun clear() = synchronized(storageLock) {
        cache.clear()
        // 清理后不再恢复旧磁盘数据；旧请求的保存和删除均受同一代次锁保护。
        restored = true
        storageOperation { store?.clear() }
    }

    /** 在 IO 线程恢复一次；过期但仍在保留期的条目仅供先展示。 */
    fun restore() = synchronized(storageLock) {
        if (restored) return@synchronized
        restored = true
        storageOperation {
            val millis = nowMillis()
            val nanos = nowNanos()
            store?.read()?.forEach { entry ->
                val ageMillis = millis - entry.fetchedAtMillis
                if (entry.fetchedAtMillis <= 0L || ageMillis < 0L || ageMillis >= retentionNanos / 1_000_000L) {
                    store.remove(entry.key)
                } else if (cacheable(entry.value)) {
                    val ageNanos = ageMillis * 1_000_000L
                    cache.put(entry.key, Snapshot(entry.value, nanos - ageNanos),
                        retentionNanos - ageNanos, cache.generation())
                }
            }
        }
    }

    /** 仓库目录确认不可见后同步移除磁盘条目，避免下次冷启动再次显示。 */
    fun removeWhere(expectedGeneration: Long = cache.generation(), predicate: (K) -> Boolean) = synchronized(storageLock) {
        if (cache.generation() != expectedGeneration) return@synchronized
        cache.snapshot().keys.filter(predicate).forEach { key -> remove(key, expectedGeneration) }
    }

    private fun remove(key: K, generation: Long) = synchronized(storageLock) {
        if (cache.generation() != generation) return@synchronized
        cache.remove(key, generation)
        storageOperation { store?.remove(key) }
    }

    private fun storageOperation(action: () -> Unit) {
        try {
            action()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // 本地缓存故障不改变网络成功结果，也不输出私有仓库内容或账号信息。
            AppDiagnostics.record(diagnosticCategory, "本地缓存暂不可用，将使用网络数据", DiagnosticLevel.WARN, error = failure)
        }
    }

    suspend fun get(key: K, forceRefresh: Boolean = false, fetch: suspend () -> V): V {
        restore()
        val generation = cache.generation()
        val result = requests.execute(RequestKey(generation, key)) {
            val cached = cache.get(key)
            if (!forceRefresh && cached != null && nowNanos() - cached.fetchedAtNanos < freshNanos) {
                AppDiagnostics.record(diagnosticCategory, "cache_source=local hit=true persistent=${store != null}", result = DiagnosticResult.SUCCESS)
                cached.value
            } else {
                try {
                    val value = fetch()
                    AppDiagnostics.record(diagnosticCategory, "cache_source=network force=$forceRefresh persistent=${store != null}", result = DiagnosticResult.SUCCESS)
                    currentCoroutineContext().ensureActive()
                    synchronized(storageLock) {
                        if (cache.generation() != generation) throw CancellationException("登录会话已切换")
                        if (cacheable(value)) {
                            cache.put(key, Snapshot(value, nowNanos()), retentionNanos, generation)
                            storageOperation { store?.write(StoredRequestCacheEntry(key, value, nowMillis())) }
                        } else {
                            remove(key, generation)
                        }
                    }
                    value
                } catch (error: HttpException) {
                    // 权限或资源已失效，不能继续将旧数据作为可用缓存展示。
                    if (error.code() in listOf(401, 403, 404)) remove(key, generation)
                    throw error
                }
            }
        }
        currentCoroutineContext().ensureActive()
        if (cache.generation() != generation) throw CancellationException("登录会话已切换")
        return result
    }
}
