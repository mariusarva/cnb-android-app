package top.maimaioo.cnbapp.android.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import retrofit2.HttpException

/** 成功结果按键限量缓存：有效期内复用，保留期内可先展示旧值；刷新失败不覆盖旧值。 */
internal class KeyedCachedRequest<K : Any, V>(
    maxEntries: Int,
    private val freshNanos: Long,
    private val retentionNanos: Long = 60 * 60_000_000_000L,
    private val nowNanos: () -> Long = System::nanoTime,
    private val cacheable: (V) -> Boolean = { true },
) {
    private data class Snapshot<V>(val value: V, val fetchedAtNanos: Long)
    private data class RequestKey<K>(val generation: Long, val key: K)
    private val cache = BoundedExpiringCache<K, Snapshot<V>>(maxEntries, nowNanos)
    private val requests = SingleFlight<RequestKey<K>, V>()

    fun peek(key: K): V? = cache.get(key)?.value
    fun snapshot(): Map<K, V> = cache.snapshot().mapValues { it.value.value }
    fun clear() = cache.clear()

    suspend fun get(key: K, forceRefresh: Boolean = false, fetch: suspend () -> V): V {
        val generation = cache.generation()
        val result = requests.execute(RequestKey(generation, key)) {
            val cached = cache.get(key)
            if (!forceRefresh && cached != null && nowNanos() - cached.fetchedAtNanos < freshNanos) {
                cached.value
            } else {
                try {
                    val value = fetch()
                    currentCoroutineContext().ensureActive()
                    if (cache.generation() != generation) throw CancellationException("登录会话已切换")
                    if (cacheable(value)) {
                        cache.put(key, Snapshot(value, nowNanos()), retentionNanos, generation)
                    } else {
                        cache.remove(key, generation)
                    }
                    value
                } catch (error: HttpException) {
                    // 权限或资源已失效，不能继续将旧数据作为可用缓存展示。
                    if (error.code() in listOf(401, 403, 404)) cache.remove(key, generation)
                    throw error
                }
            }
        }
        currentCoroutineContext().ensureActive()
        if (cache.generation() != generation) throw CancellationException("登录会话已切换")
        return result
    }
}
