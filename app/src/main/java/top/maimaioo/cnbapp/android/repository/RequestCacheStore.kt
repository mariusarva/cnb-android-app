package top.maimaioo.cnbapp.android.repository

/** 落盘时间使用墙上时钟；恢复时换算为本进程的单调时钟，不能重新开始有效期。 */
data class StoredRequestCacheEntry<K, V>(val key: K, val value: V, val fetchedAtMillis: Long)

/** 可选的成功结果持久化；调用方负责账号绑定，缓存层负责与清理代次同步。 */
interface RequestCacheStore<K, V> {
    fun read(): List<StoredRequestCacheEntry<K, V>>
    fun write(entry: StoredRequestCacheEntry<K, V>)
    fun remove(key: K)
    fun clear()
}
