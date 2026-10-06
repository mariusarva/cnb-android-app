package top.maimaioo.cnbapp.android.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 短时复用成功响应，并让并发调用共用一次请求；清理后拒绝旧请求回填。 */
internal class CachedRequest<T>(
    private val ttlNanos: Long,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private data class Entry<T>(val value: T, val createdAt: Long)

    private val requestMutex = Mutex()
    private val lock = Any()
    private var generation = 0L
    private var entry: Entry<T>? = null

    suspend fun get(fetch: suspend () -> T): T {
        val requestGeneration = synchronized(lock) { generation }
        return requestMutex.withLock {
            synchronized(lock) {
                checkGeneration(requestGeneration)
                entry?.takeIf { nanoTime() - it.createdAt < ttlNanos }?.let { return@withLock it.value }
            }
            val value = fetch()
            synchronized(lock) {
                checkGeneration(requestGeneration)
                entry = Entry(value, nanoTime())
            }
            value
        }
    }

    fun clear() = synchronized(lock) {
        generation++
        entry = null
    }

    private fun checkGeneration(expected: Long) {
        if (generation != expected) throw CancellationException("会话缓存已失效")
    }
}
