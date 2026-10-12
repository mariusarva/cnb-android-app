package top.maimaioo.cnbapp.android.repository

internal class BoundedExpiringCache<K, V>(private val maxEntries: Int, private val nowNanos: () -> Long = System::nanoTime) {
    private data class Entry<V>(val value: V, val insertedAtNanos: Long, val ttlNanos: Long)

    private val entries = LinkedHashMap<K, Entry<V>>(maxEntries, 0.75f, true)
    private var generation = 0L

    @Synchronized
    fun generation(): Long = generation

    @Synchronized
    fun get(key: K): V? {
        val entry = entries[key] ?: return null
        if (entry.ttlNanos != Long.MAX_VALUE && nowNanos() - entry.insertedAtNanos >= entry.ttlNanos) {
            entries.remove(key)
            return null
        }
        return entry.value
    }

    @Synchronized
    fun put(key: K, value: V, ttlNanos: Long, expectedGeneration: Long) {
        if (generation != expectedGeneration) return
        entries[key] = Entry(value, nowNanos(), ttlNanos)
        while (entries.size > maxEntries) {
            val eldest = entries.entries.iterator()
            eldest.next()
            eldest.remove()
        }
    }

    @Synchronized
    fun snapshot(): Map<K, V> = entries.keys.toList().mapNotNull { key ->
        get(key)?.let { key to it }
    }.toMap()

    @Synchronized
    fun remove(key: K, expectedGeneration: Long) {
        if (generation == expectedGeneration) entries.remove(key)
    }

    @Synchronized
    fun clear() {
        generation++
        entries.clear()
    }

}
