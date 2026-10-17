package top.maimaioo.cnbapp.android.data.local

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import top.maimaioo.cnbapp.android.data.model.Repo
import top.maimaioo.cnbapp.android.data.model.User
import top.maimaioo.cnbapp.android.data.model.HomeMutation
import top.maimaioo.cnbapp.android.data.model.HomeMutationResult
import top.maimaioo.cnbapp.android.data.model.HomeOperation
import top.maimaioo.cnbapp.android.data.model.HomeRemoteState
import top.maimaioo.cnbapp.android.data.model.validHomePath
import java.util.UUID

@Serializable
enum class HomeLayout(val label: String) { CARDS("项目卡片"), COMPACT("紧凑列表") }

@Serializable
data class HomePreferencesSnapshot(
    val layout: HomeLayout = HomeLayout.CARDS,
    val accounts: Map<String, List<Repo>> = emptyMap(),
    val accountLayouts: Map<String, HomeLayout> = emptyMap(),
    val syncAccounts: Map<String, HomeSyncAccount> = emptyMap(),
)

/** 只保存首页偏好；私有仓库路径继续使用 Keystore 加密，不与远端 Star 同步。 */
interface HomePreferencesStorage {
    fun read(): String?
    fun write(value: String)
}

class EncryptedHomePreferencesStorage(context: Context) : HomePreferencesStorage {
    private val preferences = createEncryptedPreferences(context.applicationContext, "cnb_home_secure")
    override fun read(): String? = preferences.getString("home", null)
    override fun write(value: String) {
        check(preferences.edit().putString("home", value).commit()) { "首页设置保存失败，请重试" }
    }
}

/** 账号界面、待同步意图和冻结批次一次加密提交；旧布局仅作为首次迁移种子。 */
class HomePreferences(private val storage: HomePreferencesStorage) {
    private val json = Json { ignoreUnknownKeys = true }
    private var storageProblem = false
    private val _state = MutableStateFlow(readSnapshot())
    val state: StateFlow<HomePreferencesSnapshot> = _state

    @Synchronized
    fun setLayout(layout: HomeLayout) = save(_state.value.copy(layout = layout))

    fun layoutFor(account: String?): HomeLayout = _state.value.accountLayouts[account] ?: _state.value.layout

    @Synchronized
    fun setLayout(account: String, layout: HomeLayout) {
        if (layoutFor(account) == layout) return
        val sync = syncAccount(account)
        val updated = sync.copy(pending = sync.pending + change(HomeOperation("set_layout", layout = layout.wireName())))
        save(_state.value.copy(accountLayouts = _state.value.accountLayouts + (account to layout),
            syncAccounts = _state.value.syncAccounts + (account to updated)))
    }

    @Synchronized
    fun setPinned(account: String, repo: Repo, pinned: Boolean, position: Int? = null) {
        require(account.isNotBlank() && repo.path.isNotBlank()) { "账号或仓库资料暂不可用" }
        val current = _state.value.accounts[account].orEmpty()
        val next = current.filterNot { it.path == repo.path }.let {
            if (pinned && current.any { old -> old.path == repo.path }) current
            else if (pinned) it.toMutableList().apply { add(position?.coerceIn(0, size) ?: size, repo.homeSnapshot()) } else it
        }
        require(next.size <= MAX_PINNED) { "常用项目最多支持 $MAX_PINNED 个仓库" }
        if (current == next) return
        require(validHomePath(repo.path)) { "仓库路径暂不支持同步" }
        val sync = syncAccount(account)
        val previousUnpin = sync.pending.lastOrNull { it.operation.type == "unpin" && it.operation.path == repo.path }
        var pending = sync.pending + change(
            HomeOperation(if (pinned) "pin" else "unpin", path = repo.path,
                expectedRemovalRevision = if (pinned) sync.confirmed?.removalRevisions?.get(repo.path) ?: 0L else null),
            afterUnpin = if (pinned) previousUnpin?.id else null,
        )
        if (pinned && position != null) pending = pending + change(HomeOperation("reorder", paths = next.map(Repo::path)))
        save(_state.value.copy(accounts = _state.value.accounts + (account to next),
            syncAccounts = _state.value.syncAccounts + (account to sync.copy(pending = pending))))
    }

    /** 仅重排仍存在的项目；不恢复排序期间被其他入口解除的项目。 */
    @Synchronized
    fun reorder(account: String, paths: List<String>) {
        val current = _state.value.accounts[account].orEmpty()
        val byPath = current.associateBy(Repo::path)
        val next = paths.distinct().mapNotNull(byPath::get) + current.filterNot { it.path in paths }
        if (next == current) return
        val sync = syncAccount(account)
        save(_state.value.copy(accounts = _state.value.accounts + (account to next), syncAccounts = _state.value.syncAccounts +
            (account to sync.copy(pending = sync.pending + change(HomeOperation("reorder", paths = next.map(Repo::path)))))))
    }

    fun syncFor(account: String): HomeSyncAccount = syncAccount(account)

    /** 首次导入严格保留云端顺序/布局；即使是有效空配置也不恢复已解除项目。 */
    @Synchronized
    fun acceptRemote(account: String, remote: HomeRemoteState, now: Long): Int {
        remote.validated()
        val sync = syncAccount(account)
        check(sync.inFlight == null) { "必须先确认冻结请求" }
        require(remote.revision >= (sync.confirmed?.revision ?: 0)) { "同步版本不能倒退" }
        var pending = sync.pending
        if (!sync.migrated) {
            val imported = sync.originalProjects.filter { it.path !in remote.pinnedPaths && it.path !in remote.removalRevisions }
                .map { change(HomeOperation("pin", path = it.path, expectedRemovalRevision = 0), imported = true) }
            val layout = if (!remote.initialized) listOf(change(HomeOperation("set_layout", layout = sync.originalLayout.wireName()), imported = true)) else emptyList()
            pending = imported + layout + pending
        }
        val filtered = pending.filterNot { change ->
            change.operation.type == "pin" && change.afterUnpin == null &&
                change.operation.expectedRemovalRevision != (remote.removalRevisions[change.operation.path] ?: 0L)
        }
        publishAccount(account, sync.copy(confirmed = remote, migrated = true, pending = filtered, lastSuccessMillis = now))
        return pending.size - filtered.size
    }

    /** 重放之前先持久化批次；重试直接取原对象，不更新 base revision 或请求内容。 */
    @Synchronized
    fun freezeMutation(account: String): FrozenHomeMutation? {
        val saved = syncAccount(account)
        saved.inFlight?.let { return it }
        val sync = saved.copy(pending = compactHomeChanges(saved.pending))
        val remote = sync.confirmed ?: return null
        if (sync.pending.isEmpty() && remote.initialized) return null
        val selected = mutableListOf<HomeLocalChange>()
        val changedPaths = hashSetOf<String>()
        val singletonTypes = hashSetOf<String>()
        for (change in sync.pending) {
            val op = change.operation
            if (change.afterUnpin != null || selected.size == 202) break
            if (op.type == "pin" || op.type == "unpin") {
                if (!changedPaths.add(requireNotNull(op.path))) break
            } else if (!singletonTypes.add(op.type)) break
            val candidate = selected + change
            val request = HomeMutation(baseRevision = remote.revision, mutationId = "00000000-0000-0000-0000-000000000000", operations = candidate.map { it.operation })
            if (json.encodeToString(request).toByteArray(Charsets.UTF_8).size > 64_000) break
            selected.add(change)
        }
        check(sync.pending.isEmpty() || selected.isNotEmpty()) { "解除操作的因果依赖尚未确认" }
        val frozen = FrozenHomeMutation(HomeMutation(baseRevision = remote.revision,
            mutationId = UUID.randomUUID().toString(), operations = selected.map { it.operation }), selected.map { it.id })
        saveSync(account, sync.copy(inFlight = frozen))
        return frozen
    }

    @Synchronized
    fun recordCheck(account: String, now: Long) = saveSync(account, syncAccount(account).copy(lastSuccessMillis = now))

    @Synchronized
    fun releaseRejected(account: String, frozen: FrozenHomeMutation) {
        val sync = syncAccount(account)
        check(sync.inFlight == frozen)
        saveSync(account, sync.copy(inFlight = null))
    }

    /** 只确认该批次；晚于请求发起的本机修改继续重放，不能被旧响应覆盖。 */
    @Synchronized
    fun acknowledge(account: String, frozen: FrozenHomeMutation, result: HomeMutationResult, now: Long) {
        result.state.validated()
        require(result.appliedRevision in 1..result.state.revision)
        val sync = syncAccount(account)
        check(sync.inFlight == frozen)
        require(result.state.revision >= (sync.confirmed?.revision ?: 0)) { "同步版本不能倒退" }
        val completed = frozen.changeIds.toSet()
        val pending = sync.pending.filterNot { it.id in completed }.map { change ->
            if (change.afterUnpin in completed) change.copy(afterUnpin = null,
                operation = change.operation.copy(expectedRemovalRevision = result.appliedRevision)) else change
        }
        publishAccount(account, sync.copy(confirmed = result.state, pending = pending, inFlight = null, lastSuccessMillis = now))
    }

    /** 仅明确的未执行冲突允许重新组批；网络失败仍保留原批次。 */
    @Synchronized
    fun rejectMutation(account: String, frozen: FrozenHomeMutation, remote: HomeRemoteState, pinConflicts: List<String> = emptyList()): Int {
        remote.validated()
        val sync = syncAccount(account)
        check(sync.inFlight == frozen)
        require(remote.revision >= (sync.confirmed?.revision ?: 0)) { "同步版本不能倒退" }
        val rejectedPins = sync.pending.filter { it.operation.type == "pin" && it.afterUnpin == null &&
            (it.operation.path in pinConflicts || it.operation.expectedRemovalRevision != (remote.removalRevisions[it.operation.path] ?: 0L)) }
        val discard = rejectedPins.mapTo(hashSetOf()) { it.id }
        val pending = sync.pending.filterNot { it.id in discard || (it.imported && it.operation.type == "set_layout" && remote.initialized) }
        publishAccount(account, sync.copy(confirmed = remote, inFlight = null, pending = pending))
        return rejectedPins.size
    }

    private fun syncAccount(account: String): HomeSyncAccount = _state.value.syncAccounts[account] ?: HomeSyncAccount(
        originalProjects = _state.value.accounts[account].orEmpty(), originalLayout = layoutFor(account))

    private fun change(operation: HomeOperation, afterUnpin: String? = null, imported: Boolean = false) =
        HomeLocalChange(UUID.randomUUID().toString(), operation, afterUnpin, imported)

    private fun saveSync(account: String, sync: HomeSyncAccount) =
        save(_state.value.copy(syncAccounts = _state.value.syncAccounts + (account to sync)))

    private fun publishAccount(account: String, sync: HomeSyncAccount) {
        val (paths, layout) = projectHomeState(requireNotNull(sync.confirmed), sync.pending)
        require(paths.size <= MAX_PINNED) { "合并后超过 100 个项目，请先解除部分项目再同步" }
        val known = (sync.originalProjects + _state.value.accounts[account].orEmpty()).associateBy(Repo::path)
        val repos = paths.map { path -> known[path] ?: Repo(path = path, name = path.substringAfterLast('/')) }
        save(_state.value.copy(accounts = _state.value.accounts + (account to repos),
            accountLayouts = _state.value.accountLayouts + (account to layout),
            syncAccounts = _state.value.syncAccounts + (account to sync)))
    }

    private fun readSnapshot(): HomePreferencesSnapshot = runCatching {
        storage.read()?.let { json.decodeFromString<HomePreferencesSnapshot>(it) }
    }.onFailure { storageProblem = true }.getOrNull()?.let { saved ->
        saved.copy(accounts = saved.accounts.filterKeys(String::isNotBlank).mapValues { (_, repos) ->
            repos.filter { it.path.isNotBlank() }.distinctBy(Repo::path).take(MAX_PINNED).map(Repo::homeSnapshot)
        })
    } ?: HomePreferencesSnapshot()

    private fun save(snapshot: HomePreferencesSnapshot) {
        if (snapshot == _state.value) return
        check(!storageProblem) { "首页设置暂时无法读取，原数据已保留" }
        storage.write(json.encodeToString(snapshot))
        _state.value = snapshot
    }

    companion object {
        const val MAX_PINNED = 100
        fun accountKey(user: User?): String? = when {
            user == null -> null
            user.id > 0 -> "id:${user.id}"
            user.username.isNotBlank() -> "user:${user.username.lowercase(java.util.Locale.ROOT)}"
            else -> null
        }
    }
}

/** 首页只需要识别与访问边界，不持久化简介、人员和构建内容。 */
private fun Repo.homeSnapshot() = Repo(
    id = id, name = name, path = path, visibility = visibility, visibilityLevel = visibilityLevel,
)
