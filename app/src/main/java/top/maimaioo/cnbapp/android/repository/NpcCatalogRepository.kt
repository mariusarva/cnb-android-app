package top.maimaioo.cnbapp.android.repository

import java.text.SimpleDateFormat
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import retrofit2.HttpException
import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.data.model.DefaultNpcRepositoryPaths
import top.maimaioo.cnbapp.android.data.model.NpcCatalogState
import top.maimaioo.cnbapp.android.data.model.NpcRepositoryEntry
import top.maimaioo.cnbapp.android.data.model.NpcRole
import top.maimaioo.cnbapp.android.data.model.NpcStarredRepo
import top.maimaioo.cnbapp.android.network.CNBApiService

/** 收藏目录与 NPC 配置共用串行请求节奏，避免打开评论输入框时集中请求触发限流。 */
class NpcCatalogRepository(
    private val api: CNBApiService,
    private val settingsCache: NpcSettingsCache = InMemoryNpcSettingsCache(),
    private val catalogSnapshotCache: NpcCatalogSnapshotCache =
        settingsCache as? NpcCatalogSnapshotCache ?: InMemoryNpcSettingsCache(),
) {
    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = true }
    private var persistedCatalogSnapshot = readCatalogSnapshot()
    private val mutableState = MutableStateFlow(
        NpcCatalogState(
            entries = persistedCatalogSnapshot?.entries?.map(::restoreEntry)
                ?.takeIf { it.isNotEmpty() } ?: restoredDefaultEntries(),
        ),
    )
    val state: StateFlow<NpcCatalogState> = mutableState.asStateFlow()
    private var generation = 0L
    private var loadingJob: Job? = null
    private var lastAttemptAt: Long? = null
    private var lastSuccessAt: Long? = persistedCatalogSnapshot
        ?.takeIf(::isSnapshotCacheComplete)
        ?.checkedAtMillis
    private var retryAfterAt = 0L
    private var nextRequestAt = 0L

    /** 目录在成功校验后 7 天内直接复用；到期后只刷新新增或已修改仓库的角色配置。 */
    suspend fun load(force: Boolean = false) = withContext(Dispatchers.IO) {
        val currentJob = currentCoroutineContext()[Job]
        val requestGeneration = synchronized(lock) {
            val now = monotonicMillis()
            val wallNow = System.currentTimeMillis()
            if (mutableState.value.loading) {
                if (loadingJob?.isActive != false) return@withContext
                // 前台资格重验会取消预热；取消中的旧任务不能挡住恢复后的新任务。
                generation += 1L
                lastAttemptAt = null
                loadingJob = null
                mutableState.value = mutableState.value.copy(loading = false)
            }
            if (now < retryAfterAt) {
                if (force && mutableState.value.error == null) {
                    mutableState.value = mutableState.value.copy(error = "NPC 请求暂不可用，请稍后刷新")
                }
                return@withContext
            }
            if (lastAttemptAt?.let { now - it < MIN_REFRESH_INTERVAL_MILLIS } == true) {
                if (force) {
                    mutableState.value = mutableState.value.copy(error = "NPC 列表刚刚同步过，请 30 秒后再刷新")
                }
                return@withContext
            }
            if (!force && lastSuccessAt?.let { wallNow >= it && wallNow - it < CACHE_TTL_MILLIS } == true) {
                return@withContext
            }
            lastAttemptAt = now
            // 新一轮会逐步发布结果，取消后不能把未完成的目录当成上一轮成功缓存。
            lastSuccessAt = null
            loadingJob = currentJob
            mutableState.value = mutableState.value.copy(loading = true, error = null)
            generation
        }

        try {
            loadCatalog(requestGeneration, force)
        } catch (cancelled: CancellationException) {
            synchronized(lock) {
                if (generation == requestGeneration && loadingJob === currentJob) lastAttemptAt = null
            }
            throw cancelled
        } finally {
            // clear() 后的新会话可能已开始另一轮加载，旧请求不能改写其状态。
            synchronized(lock) {
                if (generation == requestGeneration && loadingJob === currentJob) {
                    mutableState.value = mutableState.value.copy(loading = false)
                    loadingJob = null
                }
            }
        }
    }

    /** 登出或切换账号时取消在途请求并清空目录状态，公开配置磁盘缓存仍可复用。 */
    fun clear() {
        val oldJob = synchronized(lock) {
            generation++
            val previousJob = loadingJob
            loadingJob = null
            lastAttemptAt = null
            lastSuccessAt = null
            retryAfterAt = 0L
            nextRequestAt = 0L
            persistedCatalogSnapshot = null
            catalogSnapshotCache.clearCatalogSnapshot()
            mutableState.value = NpcCatalogState(entries = defaultEntries())
            previousJob
        }
        oldJob?.cancel()
    }

    private suspend fun loadCatalog(requestGeneration: Long, force: Boolean) {
        val (previous, previousSnapshot) = synchronized(lock) {
            ensureCurrent(requestGeneration)
            mutableState.value.entries.associateBy { it.path.catalogKey() } to persistedCatalogSnapshot
        }
        val entries = linkedMapOf<String, NpcRepositoryEntry>()
        defaultEntries().forEach { entry ->
            entries[entry.path.catalogKey()] = previous[entry.path.catalogKey()] ?: entry
        }
        val hiddenPaths = mutableSetOf<String>()
        val directoryRepos = linkedMapOf<String, NpcStarredRepo>()
        val problems = CatalogProblems()
        var catalogFingerprint: String? = null

        fun keepPreviousEntries() {
            previous.forEach { (key, entry) ->
                if (key !in hiddenPaths) entries.putIfAbsent(key, entry)
            }
        }

        try {
            try {
                var previousPagePaths: List<String>? = null
                var completed = false
                for (page in 1..MAX_PAGE_COUNT) {
                    val repos = request(requestGeneration) {
                        api.getStarredNpcRepos(page = page, pageSize = PAGE_SIZE)
                    }
                    if (repos.isEmpty()) {
                        completed = true
                        break
                    }
                    val pagePaths = repos.map { it.path }
                    if (pagePaths == previousPagePaths) break
                    previousPagePaths = pagePaths
                    repos.forEach { repo ->
                        val path = repo.path.validRepositoryPath() ?: return@forEach
                        val key = path.catalogKey()
                        directoryRepos[key] = repo
                        if (repo.isSecretRepository) {
                            hiddenPaths += key
                            entries.remove(key)
                            settingsCache.remove(path)
                        } else if (key !in hiddenPaths) {
                            val cached = previous[key]
                            val savedSettings = readCachedSettings(path)
                            val defaultBranch = repo.defaultBranch?.validBranchName()
                                ?: cached?.defaultBranch
                                ?: savedSettings?.defaultBranch
                            val sameBranch = repo.defaultBranch?.validBranchName()
                                ?.let { it == cached?.defaultBranch } ?: true
                            entries[key] = NpcRepositoryEntry(
                                path = entries[key]?.path ?: path,
                                description = repo.description,
                                roles = if (sameBranch) cached?.roles.orEmpty() else emptyList(),
                                defaultRole = if (sameBranch) cached?.defaultRole else null,
                                defaultBranch = defaultBranch,
                                repositoryUpdatedAt = (repo.updatedAt ?: repo.lastActivity)
                                    ?.takeIf(String::isNotBlank),
                                avatarUrl = repo.group?.avatar ?: repo.owner?.avatar ?: cached?.avatarUrl,
                                avatarUsername = repo.owner?.username?.takeIf { repo.group == null }
                                    ?: cached?.avatarUsername,
                                avatarGroupPath = repo.group?.path?.takeIf(String::isNotBlank)
                                    ?: cached?.avatarGroupPath
                                    ?: repo.path.substringBeforeLast('/').takeIf { repo.owner == null },
                            )
                        }
                    }
                    // 先让刚发现的 NPC 可直接 @，角色配置随后逐个补齐。
                    publish(requestGeneration, entries.values.toList(), problems)
                }
                if (!completed) {
                    problems.starredUnavailable = true
                    keepPreviousEntries()
                } else {
                    catalogFingerprint = directoryFingerprint(directoryRepos.values)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (limited: CatalogRateLimited) {
                keepPreviousEntries()
                throw limited
            } catch (error: HttpException) {
                problems.starredUnavailable = true
                problems.authorizationRequired = error.code() == 401 || error.code() == 403
                keepPreviousEntries()
            } catch (_: Exception) {
                problems.starredUnavailable = true
                keepPreviousEntries()
            }
            publish(requestGeneration, entries.values.toList(), problems)

            val directoryUnchanged = catalogFingerprint != null &&
                catalogFingerprint == previousSnapshot?.fingerprint
            for ((key, entry) in entries.toMap()) {
                currentCoroutineContext().ensureActive()
                val staleSettings = readCachedSettings(entry.path)
                val directoryRepo = directoryRepos[key]
                val unchangedRevisionCache = directoryUnchanged &&
                    directoryRepo?.let { it.updatedAt ?: it.lastActivity }?.isNotBlank() == true &&
                    staleSettings != null &&
                    staleSettings.repositoryUpdatedAt == entry.repositoryUpdatedAt &&
                    settingsMatchBranch(staleSettings, entry)
                if (unchangedRevisionCache) {
                    entries[key] = applySettings(entry, requireNotNull(staleSettings))
                    if (staleSettings?.configurationFound == false) problems.missingConfigurations++
                    continue
                }
                if (staleSettings != null && settingsMatchBranch(staleSettings, entry)) {
                    entries[key] = applySettings(entry, staleSettings)
                    publish(requestGeneration, entries.values.toList(), problems)
                }
                val updated = try {
                    readRepositoryConfiguration(requestGeneration, entry, force, problems)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (limited: CatalogRateLimited) {
                    throw limited
                } catch (error: HttpException) {
                    if (error.code() == 404) {
                        problems.missingConfigurations++
                        writeCachedSettings(
                            entry.path,
                            CachedNpcSettings(
                                defaultBranch = entry.defaultBranch,
                                repositoryUpdatedAt = entry.repositoryUpdatedAt,
                                configurationFound = false,
                                fetchedAtMillis = System.currentTimeMillis(),
                            ),
                        )
                        entry.copy(roles = emptyList(), defaultRole = null)
                    } else {
                        problems.failedConfigurations++
                        entries[key] ?: entry
                    }
                } catch (_: Exception) {
                    problems.failedConfigurations++
                    entries[key] ?: entry
                }
                entries[key] = updated
                publish(requestGeneration, entries.values.toList(), problems)
            }
            publish(requestGeneration, entries.values.toList(), problems)

            val completedSuccessfully = !problems.starredUnavailable && problems.failedConfigurations == 0
            val snapshot = catalogFingerprint?.takeIf { completedSuccessfully }?.let { fingerprint ->
                CachedNpcCatalogSnapshot(
                    fingerprint = fingerprint,
                    checkedAtMillis = System.currentTimeMillis(),
                    entries = entries.values.map { CachedNpcCatalogEntry.from(it) },
                )
            }
            synchronized(lock) {
                ensureCurrent(requestGeneration)
                if (snapshot != null) {
                    catalogSnapshotCache.writeCatalogSnapshot(json.encodeToString(snapshot))
                    persistedCatalogSnapshot = snapshot
                    lastSuccessAt = snapshot.checkedAtMillis
                } else {
                    lastSuccessAt = null
                    retryAfterAt = maxOf(retryAfterAt, monotonicMillis() + FAILURE_RETRY_MILLIS)
                }
            }
        } catch (_: CatalogRateLimited) {
            problems.rateLimited = true
            publish(requestGeneration, entries.values.toList(), problems)
            synchronized(lock) {
                ensureCurrent(requestGeneration)
                lastSuccessAt = null
            }
        }
    }

    private suspend fun readRepositoryConfiguration(
        requestGeneration: Long,
        entry: NpcRepositoryEntry,
        force: Boolean,
        problems: CatalogProblems,
    ): NpcRepositoryEntry {
        val cached = readCachedSettings(entry.path)
        val now = System.currentTimeMillis()
        if (cached != null && isCachedSettingsUsable(cached, entry, now, force)) {
            if (!cached.configurationFound) problems.missingConfigurations++
            return applySettings(entry, cached)
        }

        val response = request(requestGeneration) {
            // 省略 ref，让服务端按仓库默认分支解析，支持非 main 的 NPC 仓库。
            api.getContentsAtPath(entry.path, ".cnb/settings.yml")
        }
        require(response.size <= MAX_CONFIG_BYTES)
        val encoded = requireNotNull(response.content)
        require(encoded.length <= MAX_ENCODED_CONFIG_CHARS)
        val source = if (response.encoding.equals("base64", ignoreCase = true)) {
            decodeBase64Utf8(encoded)
        } else {
            encoded
        }
        require(source.toByteArray(Charsets.UTF_8).size <= MAX_CONFIG_BYTES)
        val settings = parseNpcSettings(source, entry).copy(
            defaultBranch = entry.defaultBranch,
            repositoryUpdatedAt = entry.repositoryUpdatedAt,
            fetchedAtMillis = System.currentTimeMillis(),
        )
        writeCachedSettings(entry.path, settings)
        return applySettings(entry, settings)
    }

    private fun readCachedSettings(repositoryPath: String): CachedNpcSettings? {
        val serialized = settingsCache.read(repositoryPath) ?: return null
        return try {
            json.decodeFromString<CachedNpcSettings>(serialized)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun writeCachedSettings(repositoryPath: String, settings: CachedNpcSettings) {
        settingsCache.write(repositoryPath, json.encodeToString(settings))
    }

    private fun applySettings(entry: NpcRepositoryEntry, settings: CachedNpcSettings): NpcRepositoryEntry {
        val roles = if (settings.configurationFound) {
            settings.roles.map { role ->
                NpcRole(
                    name = role.name,
                    slogan = role.slogan,
                    avatarUrl = resolveNpcAvatarUrl(entry.path, entry.defaultBranch, role.avatarSource),
                )
            }
        } else {
            emptyList()
        }
        val defaultRole = settings.defaultRole?.takeIf { name -> roles.any { it.name == name } }
        return entry.copy(roles = roles, defaultRole = defaultRole)
    }

    private fun settingsMatchBranch(settings: CachedNpcSettings, entry: NpcRepositoryEntry): Boolean =
        settings.defaultBranch == entry.defaultBranch

    private fun isCachedSettingsUsable(
        settings: CachedNpcSettings,
        entry: NpcRepositoryEntry,
        nowMillis: Long,
        force: Boolean,
    ): Boolean {
        if (!settingsMatchBranch(settings, entry)) return false
        val repositoryUpdatedAt = entry.repositoryUpdatedAt
        if (!repositoryUpdatedAt.isNullOrBlank() && !settings.repositoryUpdatedAt.isNullOrBlank()) {
            return repositoryUpdatedAt == settings.repositoryUpdatedAt
        }
        return !force && isSettingsCacheFresh(settings.fetchedAtMillis, nowMillis)
    }

    private fun readCatalogSnapshot(): CachedNpcCatalogSnapshot? {
        val serialized = catalogSnapshotCache.readCatalogSnapshot() ?: return null
        return try {
            json.decodeFromString<CachedNpcCatalogSnapshot>(serialized)
        } catch (_: SerializationException) {
            catalogSnapshotCache.clearCatalogSnapshot()
            null
        } catch (_: IllegalArgumentException) {
            catalogSnapshotCache.clearCatalogSnapshot()
            null
        }
    }

    private fun restoreEntry(cached: CachedNpcCatalogEntry): NpcRepositoryEntry {
        val entry = cached.toEntry()
        val settings = readCachedSettings(entry.path)
        return if (settings != null && settingsMatchBranch(settings, entry)) applySettings(entry, settings) else entry
    }

    /** 老版本只有配置缓存时也先恢复内置角色，不必等待 Star 目录请求完成。 */
    private fun restoredDefaultEntries(): List<NpcRepositoryEntry> = defaultEntries().map { entry ->
        val settings = readCachedSettings(entry.path) ?: return@map entry
        applySettings(entry.copy(defaultBranch = settings.defaultBranch), settings)
    }

    private fun isSnapshotCacheComplete(snapshot: CachedNpcCatalogSnapshot): Boolean {
        val now = System.currentTimeMillis()
        return snapshot.entries.all { cached ->
            val entry = cached.toEntry()
            val settings = readCachedSettings(entry.path) ?: return@all false
            isCachedSettingsUsable(settings, entry, now, force = false)
        }
    }

    private fun directoryFingerprint(repositories: Collection<NpcStarredRepo>): String {
        val records = repositories.mapNotNull { repo ->
            val path = repo.path.validRepositoryPath() ?: return@mapNotNull null
            NpcDirectoryFingerprintEntry(
                path = path.lowercase(Locale.ROOT),
                visibility = repo.visibilityLevel ?: repo.visibility,
                defaultBranch = repo.defaultBranch,
                updatedAt = repo.updatedAt,
                lastActivity = repo.lastActivity,
                description = repo.description,
                ownerUsername = repo.owner?.username,
                ownerAvatar = repo.owner?.avatar,
                groupPath = repo.group?.path,
                groupAvatar = repo.group?.avatar,
            )
        }.sortedBy(NpcDirectoryFingerprintEntry::path)
        val source = json.encodeToString(records).toByteArray(Charsets.UTF_8)
        return MessageDigest.getInstance("SHA-256")
            .digest(source)
            .joinToString("") { byte -> "%02x".format(Locale.ROOT, byte.toInt() and 0xff) }
    }

    private suspend fun <T> request(requestGeneration: Long, action: suspend () -> T): T {
        while (true) {
            currentCoroutineContext().ensureActive()
            val waitMillis = synchronized(lock) {
                ensureCurrent(requestGeneration)
                val now = monotonicMillis()
                val wait = (nextRequestAt - now).coerceAtLeast(0)
                if (wait == 0L) nextRequestAt = now + REQUEST_INTERVAL_MILLIS
                wait
            }
            if (waitMillis == 0L) break
            delay(waitMillis)
        }
        return try {
            action().also { currentCoroutineContext().ensureActive() }
        } catch (error: HttpException) {
            if (error.code() != 429) throw error
            val retryMillis = retryAfterMillis(error.response()?.headers()?.get("Retry-After"))
            synchronized(lock) {
                ensureCurrent(requestGeneration)
                val now = monotonicMillis()
                retryAfterAt = if (retryMillis > Long.MAX_VALUE - now) Long.MAX_VALUE
                else maxOf(retryAfterAt, now + retryMillis)
            }
            throw CatalogRateLimited()
        }
    }

    private fun publish(
        requestGeneration: Long,
        entries: List<NpcRepositoryEntry>,
        problems: CatalogProblems,
    ) = synchronized(lock) {
        ensureCurrent(requestGeneration)
        mutableState.value = NpcCatalogState(entries, loading = true, error = problems.message())
    }

    private fun ensureCurrent(requestGeneration: Long) {
        if (generation != requestGeneration) throw CancellationException("NPC 会话已切换")
    }
}

private class CatalogRateLimited : Exception()

private class CatalogProblems {
    var starredUnavailable = false
    var authorizationRequired = false
    var missingConfigurations = 0
    var failedConfigurations = 0
    var rateLimited = false

    fun message(): String? = buildList {
        if (authorizationRequired) {
            add("暂不能读取已 Star 的 NPC，请重新登录并确认已授权读取 Star 仓库")
        } else if (starredUnavailable) {
            add("已 Star 的 NPC 暂未完整同步")
        }
        if (failedConfigurations > 0) add("部分 NPC 的角色配置暂不可读，仍可直接 @ 仓库")
        if (missingConfigurations > 0) add("部分 NPC 未公开角色配置，可直接 @ 仓库")
        if (rateLimited) add("NPC 请求已限流，请稍后刷新")
    }.takeIf { it.isNotEmpty() }?.joinToString("；")
}

@Serializable
private data class CachedNpcCatalogSnapshot(
    val fingerprint: String,
    val checkedAtMillis: Long,
    val entries: List<CachedNpcCatalogEntry>,
)

@Serializable
private data class CachedNpcCatalogEntry(
    val path: String,
    val description: String? = null,
    val defaultBranch: String? = null,
    val repositoryUpdatedAt: String? = null,
    val avatarUrl: String? = null,
    val avatarUsername: String? = null,
    val avatarGroupPath: String? = null,
) {
    fun toEntry() = NpcRepositoryEntry(
        path = path,
        description = description,
        defaultBranch = defaultBranch,
        repositoryUpdatedAt = repositoryUpdatedAt,
        avatarUrl = avatarUrl,
        avatarUsername = avatarUsername,
        avatarGroupPath = avatarGroupPath,
    )

    companion object {
        fun from(entry: NpcRepositoryEntry) = CachedNpcCatalogEntry(
            path = entry.path,
            description = entry.description,
            defaultBranch = entry.defaultBranch,
            repositoryUpdatedAt = entry.repositoryUpdatedAt,
            avatarUrl = entry.avatarUrl,
            avatarUsername = entry.avatarUsername,
            avatarGroupPath = entry.avatarGroupPath,
        )
    }
}

@Serializable
private data class NpcDirectoryFingerprintEntry(
    val path: String,
    val visibility: String? = null,
    val defaultBranch: String? = null,
    val updatedAt: String? = null,
    val lastActivity: String? = null,
    val description: String? = null,
    val ownerUsername: String? = null,
    val ownerAvatar: String? = null,
    val groupPath: String? = null,
    val groupAvatar: String? = null,
)

private fun defaultEntries() = DefaultNpcRepositoryPaths.map { NpcRepositoryEntry(path = it) }

private fun String.catalogKey() = lowercase(Locale.ROOT)

private fun String.validRepositoryPath(): String? = trim().trim('/').takeIf { path ->
    path.split('/').let { segments ->
        segments.size >= 2 && segments.all { it.isNotEmpty() && it != "." && it != ".." }
    } && path.none { it.isWhitespace() || it.isISOControl() || it in "?#%@()\\" }
}

private fun String.validRoleName(): String? = trim().takeIf { name ->
    name.isNotEmpty() && name.length <= 128 && name.none { it.isISOControl() || it in "()@" }
}

private fun String.validBranchName(): String? = trim().takeIf { branch ->
    branch.isNotEmpty() && branch.length <= 256 && branch.none {
        it.isWhitespace() || it.isISOControl() || it in "?#%\\"
    }
}

/** 将 settings.yml 中的 avatar.src 解析为当前仓库默认分支上的原始文件地址。 */
private fun resolveNpcAvatarUrl(repoPath: String, defaultBranch: String?, source: String?): String? {
    val normalized = source?.trim()?.takeIf(String::isNotEmpty) ?: return null
    if (normalized.startsWith("//")) return "https:$normalized"
    if (normalized.startsWith("http://") || normalized.startsWith("https://")) return normalized

    val filePath = normalized.trimStart('/')
    val pathSegments = filePath.split('/')
    if (pathSegments.isEmpty() || pathSegments.any { segment ->
            segment.isEmpty() || segment == "." || segment == ".." || segment.any {
                it.isWhitespace() || it.isISOControl() || it in "?#%\\"
            }
        }) return null
    val branch = (defaultBranch ?: "main").validBranchName() ?: return null
    val repoSegments = repoPath.trim('/').split('/')
    if (repoSegments.any { it.isEmpty() || it == "." || it == ".." }) return null
    val encodedRepo = repoSegments.joinToString("/") { encodeWebPathSegment(it) }
    val encodedBranch = branch.split('/').joinToString("/") { encodeWebPathSegment(it) }
    val encodedPath = pathSegments.joinToString("/") { encodeWebPathSegment(it) }
    return "${BuildConfig.CNB_WEB_BASE_URL.trimEnd('/')}/$encodedRepo/-/git/raw/$encodedBranch/$encodedPath"
}

/** 只加载 YAML 标准值，禁止通过仓库配置构造任意 Java 对象。 */
private fun parseNpcSettings(source: String, entry: NpcRepositoryEntry): CachedNpcSettings {
    val options = LoaderOptions().apply {
        codePointLimit = MAX_CONFIG_BYTES
        maxAliasesForCollections = 30
        nestingDepthLimit = 30
        isAllowDuplicateKeys = false
    }
    val root = Yaml(SafeConstructor(options)).load<Any?>(source) as? Map<*, *>
    val npc = root?.get("npc") as? Map<*, *>
    val roles = (npc?.get("roles") as? List<*>)
        .orEmpty()
        .mapNotNull { value ->
            val role = value as? Map<*, *> ?: return@mapNotNull null
            val name = (role["name"] as? String)?.validRoleName() ?: return@mapNotNull null
            val avatar = role["avatar"] as? Map<*, *>
            CachedNpcRole(
                name = name,
                slogan = (role["slogan"] as? String)?.trim()?.takeIf(String::isNotEmpty),
                avatarSource = (avatar?.get("src") as? String)
                    ?.takeIf { resolveNpcAvatarUrl(entry.path, entry.defaultBranch, it) != null },
            )
        }
        .distinctBy(CachedNpcRole::name)
    val defaultRole = (npc?.get("defaultRole") as? String)?.validRoleName()
        ?.takeIf { name -> roles.any { it.name == name } }
    return CachedNpcSettings(roles = roles, defaultRole = defaultRole)
}

private fun encodeWebPathSegment(value: String): String =
    URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

private fun monotonicMillis() = System.nanoTime() / 1_000_000L

private fun isSettingsCacheFresh(fetchedAtMillis: Long, nowMillis: Long): Boolean =
    fetchedAtMillis > 0L && nowMillis >= fetchedAtMillis &&
        nowMillis - fetchedAtMillis < SETTINGS_CACHE_TTL_MILLIS

private fun retryAfterMillis(value: String?): Long {
    value?.trim()?.toLongOrNull()?.takeIf { it >= 0 }?.let { seconds ->
        return seconds.coerceAtMost(Long.MAX_VALUE / 1_000L) * 1_000L
    }
    val date = value?.let {
        runCatching {
            SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("GMT")
                isLenient = false
            }.parse(it)
        }.getOrNull()
    }
    return date?.let { (it.time - System.currentTimeMillis()).coerceAtLeast(0L) }
        ?: FAILURE_RETRY_MILLIS
}

private const val PAGE_SIZE = 100
private const val MAX_PAGE_COUNT = 1_000
private const val CACHE_TTL_MILLIS = 7L * 24 * 60 * 60 * 1_000
private const val SETTINGS_CACHE_TTL_MILLIS = 90L * 24 * 60 * 60 * 1_000
private const val MIN_REFRESH_INTERVAL_MILLIS = 30_000L
private const val FAILURE_RETRY_MILLIS = 60_000L
private const val REQUEST_INTERVAL_MILLIS = 500L
private const val MAX_CONFIG_BYTES = 256 * 1_024
private const val MAX_ENCODED_CONFIG_CHARS = 512 * 1_024
