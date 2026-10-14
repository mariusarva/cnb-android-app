package top.maimaioo.cnbapp.android.data.local

import android.content.Context
import top.maimaioo.cnbapp.android.auth.StoredAccountSession

/** 与 CNB 凭据分开保存的 Auth-Service 会话，可注入内存实现进行协议测试。 */
interface AccountSessionStore {
    fun readAccountSession(): StoredAccountSession?
    fun saveAccountSession(session: StoredAccountSession)
    fun clearAccountSession()
}

class EncryptedAccountSessionStore(context: Context) : AccountSessionStore {
    private val preferences = createEncryptedPreferences(context.applicationContext, "cnb_account_session_secure")

    override fun readAccountSession(): StoredAccountSession? {
        val token = preferences.getString("session_token", null)?.takeIf(String::isNotBlank) ?: return null
        val expiry = preferences.getLong("expires_at", 0L)
        return StoredAccountSession(token, expiry, preferences.getString("credential_binding", null))
    }

    override fun saveAccountSession(session: StoredAccountSession) {
        check(preferences.edit().putString("session_token", session.token)
            .putLong("expires_at", session.expiresAtMillis)
            .putString("credential_binding", session.credentialBinding).commit()) { "Unable to persist account session" }
    }

    override fun clearAccountSession() {
        check(preferences.edit().clear().commit()) { "Unable to clear account session" }
    }
}

/** 默认只供没有 Android Context 的可注入凭据实现使用，生产 TokenStore 使用加密存储。 */
internal class InMemoryAccountSessionStore : AccountSessionStore {
    private var session: StoredAccountSession? = null
    override fun readAccountSession(): StoredAccountSession? = session
    override fun saveAccountSession(session: StoredAccountSession) { this.session = session }
    override fun clearAccountSession() { session = null }
}
