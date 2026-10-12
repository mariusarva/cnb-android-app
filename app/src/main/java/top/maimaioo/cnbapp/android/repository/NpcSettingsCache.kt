package top.maimaioo.cnbapp.android.repository

import android.content.Context
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale

/** 持久化公开 NPC 配置；目录快照用于快速启动，仍由 Star 列表校验仓库是否可用。 */
interface NpcSettingsCache {
    fun read(repositoryPath: String): String?
    fun write(repositoryPath: String, value: String)
    fun remove(repositoryPath: String)
}

interface NpcCatalogSnapshotCache {
    fun readCatalogSnapshot(): String?
    fun writeCatalogSnapshot(value: String)
    fun clearCatalogSnapshot()
}

class SharedPreferencesNpcSettingsCache(context: Context) : NpcSettingsCache, NpcCatalogSnapshotCache {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    override fun read(repositoryPath: String): String? {
        val key = keyFor(repositoryPath)
        val value = preferences.getString(key, null) ?: return null
        return try {
            json.decodeFromString<CachedNpcSettings>(value)
            value
        } catch (_: SerializationException) {
            preferences.edit().remove(key).apply()
            null
        } catch (_: IllegalArgumentException) {
            preferences.edit().remove(key).apply()
            null
        }
    }

    @Synchronized
    override fun write(repositoryPath: String, value: String) {
        if (value.toByteArray(Charsets.UTF_8).size > MAX_CACHED_CONFIG_BYTES) return
        preferences.edit().putString(keyFor(repositoryPath), value).apply()
        trimCache()
    }

    @Synchronized
    override fun remove(repositoryPath: String) {
        preferences.edit().remove(keyFor(repositoryPath)).apply()
    }

    @Synchronized
    override fun readCatalogSnapshot(): String? = preferences.getString(CATALOG_SNAPSHOT_KEY, null)

    @Synchronized
    override fun writeCatalogSnapshot(value: String) {
        if (value.toByteArray(Charsets.UTF_8).size > MAX_CACHED_CATALOG_BYTES) return
        preferences.edit().putString(CATALOG_SNAPSHOT_KEY, value).apply()
    }

    @Synchronized
    override fun clearCatalogSnapshot() {
        preferences.edit().remove(CATALOG_SNAPSHOT_KEY).apply()
    }

    private fun trimCache() {
        val cached = preferences.all.entries
            .asSequence()
            .filter { it.key.startsWith(KEY_PREFIX) }
            .mapNotNull { (key, value) ->
                val encoded = value as? String ?: return@mapNotNull null
                val timestamp = runCatching {
                    json.decodeFromString<CachedNpcSettings>(encoded).fetchedAtMillis
                }.getOrNull() ?: return@mapNotNull null
                key to timestamp
            }
            .sortedByDescending { it.second }
            .drop(MAX_CACHED_CONFIGURATIONS)
            .map { it.first }
            .toList()
        if (cached.isNotEmpty()) {
            preferences.edit().also { editor -> cached.forEach { editor.remove(it) } }.apply()
        }
    }

    private fun keyFor(repositoryPath: String) = KEY_PREFIX + repositoryPath.lowercase(Locale.ROOT)

    private companion object {
        const val PREFERENCES_NAME = "npc_settings_cache"
        const val KEY_PREFIX = "repository:"
        const val CATALOG_SNAPSHOT_KEY = "catalog_snapshot"
        const val MAX_CACHED_CONFIGURATIONS = 128
        const val MAX_CACHED_CONFIG_BYTES = 16 * 1_024
        const val MAX_CACHED_CATALOG_BYTES = 512 * 1_024
    }
}

internal class InMemoryNpcSettingsCache : NpcSettingsCache, NpcCatalogSnapshotCache {
    private val values = mutableMapOf<String, String>()
    private var catalogSnapshot: String? = null

    @Synchronized
    override fun read(repositoryPath: String): String? = values[repositoryPath.lowercase(Locale.ROOT)]

    @Synchronized
    override fun write(repositoryPath: String, value: String) {
        values[repositoryPath.lowercase(Locale.ROOT)] = value
    }

    @Synchronized
    override fun remove(repositoryPath: String) {
        values.remove(repositoryPath.lowercase(Locale.ROOT))
    }

    @Synchronized
    override fun readCatalogSnapshot(): String? = catalogSnapshot

    @Synchronized
    override fun writeCatalogSnapshot(value: String) {
        catalogSnapshot = value
    }

    @Synchronized
    override fun clearCatalogSnapshot() {
        catalogSnapshot = null
    }
}

@Serializable
internal data class CachedNpcSettings(
    val roles: List<CachedNpcRole> = emptyList(),
    val defaultRole: String? = null,
    val defaultBranch: String? = null,
    val repositoryUpdatedAt: String? = null,
    val configurationFound: Boolean = true,
    val fetchedAtMillis: Long = 0L,
)

@Serializable
internal data class CachedNpcRole(
    val name: String,
    val slogan: String? = null,
    val avatarSource: String? = null,
)
