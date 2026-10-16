package top.maimaioo.cnbapp.android.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException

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

    suspend fun get(forceRefresh: Boolean = false, fetch: suspend () -> T): T {
        val (requestGeneration, previousEntry) = synchronized(lock) { generation to entry }
        return requestMutex.withLock {
            synchronized(lock) {
                checkGeneration(requestGeneration)
                // 等待期间已有调用完成刷新时复用它，避免并发手动刷新重复请求。
                entry?.takeIf {
                    (!forceRefresh || it !== previousEntry) && nanoTime() - it.createdAt < ttlNanos
                }?.let { return@withLock it.value }
            }
            val value = try {
                fetch()
            } catch (failure: HttpException) {
                if (failure.code() in setOf(401, 403, 404)) synchronized(lock) {
                    checkGeneration(requestGeneration)
                    entry = null
                }
                throw failure
            }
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
