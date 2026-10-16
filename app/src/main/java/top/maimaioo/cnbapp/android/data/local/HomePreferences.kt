package top.maimaioo.cnbapp.android.data.local

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import top.maimaioo.cnbapp.android.data.model.Repo
import top.maimaioo.cnbapp.android.data.model.User

@Serializable
enum class HomeLayout(val label: String) { CARDS("项目卡片"), COMPACT("紧凑列表") }

@Serializable
data class HomePreferencesSnapshot(
    val layout: HomeLayout = HomeLayout.CARDS,
    val accounts: Map<String, List<Repo>> = emptyMap(),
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

/** 布局属于设备，钉住列表属于账号；先保存成功再发布，避免界面误报已保存。 */
class HomePreferences(private val storage: HomePreferencesStorage) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(readSnapshot())
    val state: StateFlow<HomePreferencesSnapshot> = _state

    @Synchronized
    fun setLayout(layout: HomeLayout) = save(_state.value.copy(layout = layout))

    @Synchronized
    fun setPinned(account: String, repo: Repo, pinned: Boolean, position: Int? = null) {
        require(account.isNotBlank() && repo.path.isNotBlank()) { "账号或仓库资料暂不可用" }
        val current = _state.value.accounts[account].orEmpty()
        val next = current.filterNot { it.path == repo.path }.let {
            if (pinned && current.any { old -> old.path == repo.path }) current
            else if (pinned) it.toMutableList().apply { add(position?.coerceIn(0, size) ?: size, repo.homeSnapshot()) } else it
        }
        require(next.size <= MAX_PINNED) { "常用项目最多支持 $MAX_PINNED 个仓库" }
        save(_state.value.copy(accounts = _state.value.accounts + (account to next)))
    }

    /** 仅重排仍存在的项目；不恢复排序期间被其他入口解除的项目。 */
    @Synchronized
    fun reorder(account: String, paths: List<String>) {
        val current = _state.value.accounts[account].orEmpty()
        val byPath = current.associateBy(Repo::path)
        val next = paths.distinct().mapNotNull(byPath::get) + current.filterNot { it.path in paths }
        save(_state.value.copy(accounts = _state.value.accounts + (account to next)))
    }

    private fun readSnapshot(): HomePreferencesSnapshot = runCatching {
        storage.read()?.let { json.decodeFromString<HomePreferencesSnapshot>(it) }
    }.getOrNull()?.let { saved ->
        saved.copy(accounts = saved.accounts.filterKeys(String::isNotBlank).mapValues { (_, repos) ->
            repos.filter { it.path.isNotBlank() }.distinctBy(Repo::path).take(MAX_PINNED).map(Repo::homeSnapshot)
        })
    } ?: HomePreferencesSnapshot()

    private fun save(snapshot: HomePreferencesSnapshot) {
        if (snapshot == _state.value) return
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
