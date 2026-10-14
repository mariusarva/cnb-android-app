package top.maimaioo.cnbapp.android.data.local

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import top.maimaioo.cnbapp.android.data.model.PullRequest
import top.maimaioo.cnbapp.android.data.model.User
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticResult
import top.maimaioo.cnbapp.android.repository.PullRequestPageKey
import top.maimaioo.cnbapp.android.repository.RequestCacheStore
import top.maimaioo.cnbapp.android.repository.StoredRequestCacheEntry
import top.maimaioo.cnbapp.android.utils.isValidIssueDate

/** 当前账号的个人 PR 分页加密缓存，逐页保存，覆盖升级与进程重启后继续使用。 */
class EncryptedPullRequestPageStore(
    context: Context,
    private val currentAccount: () -> User?,
) : RequestCacheStore<PullRequestPageKey, List<PullRequest>> {
    private val appContext = context.applicationContext
    private val preferences by lazy { createEncryptedPreferences(appContext, "cnb_pull_pages_secure") }
    private val json = Json { ignoreUnknownKeys = true }
    private data class EncodedPage(val page: StoredPullRequestPage, val bytes: Int)
    private val entries = linkedMapOf<PullRequestPageKey, EncodedPage>()
    private var loadedOwner: String? = null

    @Synchronized
    override fun read(): List<StoredRequestCacheEntry<PullRequestPageKey, List<PullRequest>>> {
        loadAccount() ?: return emptyList()
        AppDiagnostics.record("pr-cache", "恢复本地 PR 分页 pages=${entries.size}", result = DiagnosticResult.SUCCESS)
        return entries.values.map { StoredRequestCacheEntry(it.page.key, it.page.pulls, it.page.fetchedAtMillis) }
    }

    @Synchronized
    override fun write(entry: StoredRequestCacheEntry<PullRequestPageKey, List<PullRequest>>) {
        val account = loadAccount() ?: return
        if (!entry.key.isPersonalQuery(account)) return
        val page = StoredPullRequestPage(entry.key, entry.value, entry.fetchedAtMillis)
        val encoded = json.encodeToString(page)
        val bytes = encoded.toByteArray(Charsets.UTF_8).size
        val editor = preferences.edit()
        entries.remove(entry.key)
        if (bytes <= MAX_PAGE_BYTES) {
            entries[entry.key] = EncodedPage(page, bytes)
            editor.putString(preferenceKey(entry.key), encoded)
        } else {
            // 过大响应不落盘，也不能继续保存同一页的旧值。
            editor.remove(preferenceKey(entry.key))
        }
        trim(editor)
        editor.apply()
    }

    @Synchronized
    override fun remove(key: PullRequestPageKey) {
        entries.remove(key)
        preferences.edit().remove(preferenceKey(key)).apply()
    }

    @Synchronized
    override fun clear() {
        loadedOwner = null
        entries.clear()
        preferences.edit().clear().apply()
    }

    private fun loadAccount(): User? {
        val account = currentAccount()?.takeIf { it.username.isNotBlank() } ?: return null
        val owner = "${account.id}:${account.username.lowercase(Locale.ROOT)}"
        if (loadedOwner == owner) return account
        entries.clear()
        val editor = preferences.edit()
        if (preferences.getString("owner", null) != owner || preferences.getInt("schema", 0) != SCHEMA_VERSION) {
            // 不接纳其他账号或未知格式的数据；不以令牌原文或安装 ID 绑定缓存。
            editor.clear().putString("owner", owner).putInt("schema", SCHEMA_VERSION)
        } else {
            preferences.all.forEach { (key, value) ->
                if (!key.startsWith(PAGE_PREFIX)) return@forEach
                val encoded = value as? String
                val bytes = encoded?.toByteArray(Charsets.UTF_8)?.size ?: 0
                val page = if (encoded != null && bytes <= MAX_PAGE_BYTES) {
                    runCatching { json.decodeFromString<StoredPullRequestPage>(encoded) }.getOrNull()
                } else null
                if (page != null && page.key.isPersonalQuery(account) &&
                    key == preferenceKey(page.key) && page.pulls.size <= page.key.pageSize) {
                    entries[page.key] = EncodedPage(page, bytes)
                } else {
                    editor.remove(key)
                }
            }
            val ordered = entries.values.sortedBy { it.page.fetchedAtMillis }
            entries.clear()
            ordered.forEach { entries[it.page.key] = it }
            trim(editor)
        }
        editor.apply()
        loadedOwner = owner
        return account
    }

    private fun trim(editor: SharedPreferences.Editor) {
        var bytes = entries.values.sumOf { it.bytes.toLong() }
        val iterator = entries.entries.iterator()
        while (iterator.hasNext() && (entries.size > MAX_PAGES || bytes > MAX_TOTAL_BYTES)) {
            val eldest = iterator.next()
            bytes -= eldest.value.bytes
            editor.remove(preferenceKey(eldest.key))
            iterator.remove()
        }
    }

    private fun PullRequestPageKey.isPersonalQuery(account: User): Boolean =
        repoPath.isNotBlank() && state in listOf("all", "open", "closed") && page > 0 && pageSize in 1..100 &&
            (updatedTimeBegin == null || isValidIssueDate(updatedTimeBegin)) &&
            ((authors.equals(account.username, ignoreCase = true) && assignees == null) ||
                (assignees.equals(account.username, ignoreCase = true) && authors == null))

    private fun preferenceKey(key: PullRequestPageKey): String = PAGE_PREFIX +
        MessageDigest.getInstance("SHA-256").digest(json.encodeToString(key).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val SCHEMA_VERSION = 1
        const val PAGE_PREFIX = "page:"
        const val MAX_PAGES = 200
        const val MAX_PAGE_BYTES = 128 * 1024
        const val MAX_TOTAL_BYTES = 2 * 1024 * 1024
    }
}

@Serializable
private data class StoredPullRequestPage(
    val key: PullRequestPageKey,
    val pulls: List<PullRequest>,
    val fetchedAtMillis: Long,
)
