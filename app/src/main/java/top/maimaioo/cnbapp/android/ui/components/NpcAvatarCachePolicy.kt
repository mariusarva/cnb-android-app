package top.maimaioo.cnbapp.android.ui.components

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import top.maimaioo.cnbapp.android.data.model.NpcRepositoryEntry
import java.security.MessageDigest
import java.util.Locale

/**
 * 公开 NPC 头像按仓库配置版本及 90 天本地期限复用，不随 App 版本变化。
 * 首次接管旧缓存沿用 URL 键；失效后改用持久化代次，避免旧请求写回污染新缓存。
 */
internal class NpcAvatarCachePolicy(
    context: Context,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val metadataByUrl = restoreMetadata()
    private val mutableKeys = MutableStateFlow(currentKeys())
    val keys: StateFlow<Map<String, String>> = mutableKeys.asStateFlow()

    /** 目录逐步加载时只更新已出现的关联，缺少的仓库不视为删除，避免反复失效。 */
    fun updateCatalog(entries: List<NpcRepositoryEntry>) {
        val signaturesByUrl = linkedMapOf<String, MutableMap<String, String>>()
        entries.forEach { entry ->
            val repositoryKey = entry.path.lowercase(Locale.ROOT)
            val fallbackUrl = normalizeCnbImageUrl(entry.avatarUrl)
                ?: entry.avatarUsername?.let { cnbUserAvatarUrl(it) }
                ?: cnbLogoUrl(entry.avatarGroupPath ?: entry.path.substringBeforeLast('/'))
            npcRoleAvatarUrls(listOf(entry)).forEach { url ->
                val roleSources = entry.roles
                    .filter { (normalizeCnbImageUrl(it.avatarUrl) ?: fallbackUrl) == url }
                    .map { "${it.name}\u0000${normalizeCnbImageUrl(it.avatarUrl).orEmpty()}" }
                    .sorted()
                val signature = fingerprint(
                    listOf(
                        repositoryKey,
                        entry.defaultBranch.orEmpty(),
                        entry.repositoryUpdatedAt.orEmpty(),
                        roleSources.joinToString("\u0001"),
                    ).joinToString("\u0002"),
                )
                signaturesByUrl.getOrPut(url) { linkedMapOf() }[repositoryKey] = signature
            }
        }

        synchronized(lock) {
            val now = nowMillis().coerceAtLeast(1L)
            val changedUrls = mutableSetOf<String>()
            signaturesByUrl.forEach { (url, signatures) ->
                val previous = metadataByUrl[url]
                // 同一 URL 可被多个仓库使用，排序聚合；分页期间沿用其他已知关联。
                val mergedSignatures = previous?.repositorySignatures.orEmpty() + signatures
                val revision = fingerprint(
                    mergedSignatures.toSortedMap().entries.joinToString("\u0000") { (path, signature) ->
                        "$path\u0001$signature"
                    },
                )
                val revisionChanged = previous?.revisionFingerprint?.takeIf(String::isNotBlank)
                    ?.let { it != revision } == true
                val expired = previous != null && previous.fetchedAtMillis > 0L &&
                    now >= previous.fetchedAtMillis && now - previous.fetchedAtMillis >= CACHE_TTL_MILLIS
                val invalidate = revisionChanged || expired
                val generation = if (invalidate) {
                    (previous?.generation ?: 0L) + 1L
                } else {
                    previous?.generation ?: 0L
                }
                val replacement = NpcAvatarCacheMetadata(
                    url = url,
                    revisionFingerprint = revision,
                    repositorySignatures = mergedSignatures,
                    generation = generation,
                    fetchedAtMillis = if (invalidate) 0L else previous?.fetchedAtMillis ?: 0L,
                    updatedAtMillis = previous?.updatedAtMillis ?: now,
                )
                if (replacement != previous) {
                    metadataByUrl[url] = replacement.copy(updatedAtMillis = now)
                    changedUrls += url
                }
            }
            persistAndPublish(changedUrls)
        }
    }

    /** 渲染及预取必须使用同一键；尚未登记的旧图片直接复用原 URL 缓存。 */
    fun keyFor(url: String): String = synchronized(lock) {
        val normalizedUrl = normalizeCnbImageUrl(url) ?: url
        metadataByUrl[normalizedUrl]?.cacheKey ?: normalizedUrl
    }

    /** 网络成功才续期；首次接管磁盘缓存补记时间，普通缓存命中不延长期限。 */
    fun recordSuccess(url: String, cacheKey: String, fromNetwork: Boolean) {
        synchronized(lock) {
            val normalizedUrl = normalizeCnbImageUrl(url) ?: return
            val previous = metadataByUrl[normalizedUrl]
                ?: NpcAvatarCacheMetadata(url = normalizedUrl)
            if (previous.cacheKey != cacheKey) return
            if (!fromNetwork && previous.fetchedAtMillis > 0L) return
            val now = nowMillis().coerceAtLeast(1L)
            metadataByUrl[normalizedUrl] = previous.copy(fetchedAtMillis = now, updatedAtMillis = now)
            persistAndPublish(setOf(normalizedUrl))
        }
    }

    private fun persistAndPublish(changedUrls: Set<String>) {
        val removedUrls = metadataByUrl.values.sortedBy { it.updatedAtMillis }
            .take((metadataByUrl.size - MAX_ENTRIES).coerceAtLeast(0))
            .map { it.url }
        removedUrls.forEach(metadataByUrl::remove)
        if (changedUrls.isNotEmpty() || removedUrls.isNotEmpty()) {
            preferences.edit().also { editor ->
                changedUrls.forEach { url ->
                    metadataByUrl[url]?.let { metadata ->
                        editor.putString(preferenceKey(url), json.encodeToString(metadata))
                    }
                }
                removedUrls.forEach { editor.remove(preferenceKey(it)) }
            }.apply()
        }
        // 一批目录更新只发布一次，使同一代次同时用于预取和可见头像。
        mutableKeys.value = currentKeys()
    }

    private fun currentKeys(): Map<String, String> = metadataByUrl.mapValues { it.value.cacheKey }

    private fun restoreMetadata(): MutableMap<String, NpcAvatarCacheMetadata> {
        val restored = preferences.all.entries.mapNotNull { (key, encoded) ->
            if (!key.startsWith(KEY_PREFIX) || encoded !is String) return@mapNotNull null
            val metadata = runCatching { json.decodeFromString<NpcAvatarCacheMetadata>(encoded) }.getOrNull()
            if (metadata == null || metadata.url.isBlank() || metadata.generation < 0L ||
                metadata.fetchedAtMillis < 0L || metadata.updatedAtMillis < 0L ||
                key != preferenceKey(metadata.url)
            ) {
                preferences.edit().remove(key).apply()
                null
            } else {
                metadata
            }
        }.sortedByDescending { it.updatedAtMillis }
        restored.drop(MAX_ENTRIES).forEach { preferences.edit().remove(preferenceKey(it.url)).apply() }
        return restored.take(MAX_ENTRIES).associateByTo(linkedMapOf()) { it.url }
    }

    private fun preferenceKey(url: String): String = KEY_PREFIX + fingerprint(url)

    private fun fingerprint(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private companion object {
        const val PREFERENCES_NAME = "npc_avatar_cache_metadata"
        const val KEY_PREFIX = "avatar:"
        const val MAX_ENTRIES = 512
        const val CACHE_TTL_MILLIS = 90L * 24 * 60 * 60 * 1_000
    }
}

@Serializable
private data class NpcAvatarCacheMetadata(
    val url: String,
    val revisionFingerprint: String = "",
    val repositorySignatures: Map<String, String> = emptyMap(),
    val generation: Long = 0L,
    val fetchedAtMillis: Long = 0L,
    val updatedAtMillis: Long = 0L,
) {
    val cacheKey: String
        get() = if (generation == 0L) url else "$url#npc-cache-$generation"
}
