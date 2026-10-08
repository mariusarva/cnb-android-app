package top.maimaioo.cnbapp.android.data.local

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import top.maimaioo.cnbapp.android.data.model.User

/** 资料与本次登录会话一起读取，令牌续期不改变会话版本。 */
data class StoredUserProfile(val sessionVersion: Long, val userJson: String?)

interface UserProfileStore {
    fun readUserProfile(): StoredUserProfile?

    /** 只有仍处于请求开始时的登录会话，才允许保存资料。 */
    fun saveUserProfile(sessionVersion: Long, userJson: String): Boolean
    fun clearUserProfile()
}

/** 复用加密存储中的资料，让冷启动先显示上次成功加载的账号，再刷新网络数据。 */
class UserProfileCache(private val store: UserProfileStore) {
    private val json = Json { ignoreUnknownKeys = true }

    fun cachedUser(): User? {
        val saved = store.readUserProfile()?.userJson ?: return null
        return try {
            json.decodeFromString<User>(saved).takeIf { it.username.isNotBlank() }
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /** 登出、切换账号或取消请求后，旧响应不能恢复已清除的资料。 */
    suspend fun refresh(loadUser: suspend () -> User): User? {
        val session = store.readUserProfile() ?: return null
        val user = loadUser()
        currentCoroutineContext().ensureActive()
        return if (store.saveUserProfile(session.sessionVersion, json.encodeToString(user))) user else null
    }

    fun clear() = store.clearUserProfile()
}
