package top.maimaioo.cnbapp.android.repository

import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap

/** 同一键的并发请求共享一次执行结果；等待者取消不会取消共享请求。 */
internal class SingleFlight<K : Any, V> {
    private val inFlight = ConcurrentHashMap<K, CompletableDeferred<V>>()

    suspend fun execute(key: K, action: suspend () -> V): V {
        val pending = CompletableDeferred<V>()
        val existing = inFlight.putIfAbsent(key, pending)
        if (existing != null) return existing.await()

        try {
            val value = action()
            pending.complete(value)
            return value
        } catch (error: Throwable) {
            pending.completeExceptionally(error)
            throw error
        } finally {
            inFlight.remove(key, pending)
        }
    }
}
