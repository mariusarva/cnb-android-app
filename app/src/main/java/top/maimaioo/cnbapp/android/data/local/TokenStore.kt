package top.maimaioo.cnbapp.android.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

interface OAuthCredentialStore {
    var accessToken: String?
    var refreshToken: String?
    var expiresAtMillis: Long

    fun clearCredentials()
    fun clear()
}

/** Encrypted storage for long-lived OAuth credentials. */
class TokenStore(context: Context) : OAuthCredentialStore {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = createEncryptedPreferences(appContext)
    private val _sessionInvalidated = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val sessionInvalidated = _sessionInvalidated.asSharedFlow()

    init {
        migrateLegacyPreferences()
        clearLegacyOAuthTransaction()
    }

    override var accessToken: String?
        get() = prefs.getString(KEY_ACCESS_TOKEN, null)
        set(value) {
            prefs.edit().putString(KEY_ACCESS_TOKEN, value).apply()
        }

    override var refreshToken: String?
        get() = prefs.getString(KEY_REFRESH_TOKEN, null)
        set(value) {
            prefs.edit().putString(KEY_REFRESH_TOKEN, value).apply()
        }

    override var expiresAtMillis: Long
        get() = prefs.getLong(KEY_EXPIRES_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_EXPIRES_AT, value).apply()
        }

    var userJson: String?
        get() = prefs.getString(KEY_USER_JSON, null)
        set(value) {
            prefs.edit().putString(KEY_USER_JSON, value).apply()
        }

    val isLoggedIn: Boolean
        get() = !accessToken.isNullOrBlank()

    override fun clearCredentials() {
        val hadCredentials = !accessToken.isNullOrBlank() || !refreshToken.isNullOrBlank()
        prefs.edit()
            .remove(KEY_ACCESS_TOKEN)
            .remove(KEY_REFRESH_TOKEN)
            .remove(KEY_EXPIRES_AT)
            .remove(KEY_USER_JSON)
            .apply()
        if (hadCredentials) _sessionInvalidated.tryEmit(Unit)
    }

    override fun clear() {
        val hadCredentials = !accessToken.isNullOrBlank() || !refreshToken.isNullOrBlank()
        prefs.edit().clear().putBoolean(KEY_MIGRATED, true).apply()
        if (hadCredentials) _sessionInvalidated.tryEmit(Unit)
    }

    private fun migrateLegacyPreferences() {
        if (prefs.getBoolean(KEY_MIGRATED, false)) return

        val legacy = appContext.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
            .putBoolean(KEY_MIGRATED, true)
            // 删除旧版 PKCE 状态/Verifier，当前 Device Flow 不持久化 OAuth 事务。
            .remove(LEGACY_PENDING_STATE)
            .remove(LEGACY_PENDING_VERIFIER)
            .remove(LEGACY_PENDING_CREATED_AT)
        if (prefs.getString(KEY_ACCESS_TOKEN, null).isNullOrBlank()) {
            legacy.getString(KEY_ACCESS_TOKEN, null)?.let { editor.putString(KEY_ACCESS_TOKEN, it) }
            legacy.getString(KEY_REFRESH_TOKEN, null)?.let { editor.putString(KEY_REFRESH_TOKEN, it) }
            if (legacy.contains(KEY_EXPIRES_AT)) {
                editor.putLong(KEY_EXPIRES_AT, legacy.getLong(KEY_EXPIRES_AT, 0L))
            }
            legacy.getString(KEY_USER_JSON, null)?.let { editor.putString(KEY_USER_JSON, it) }
        }

        if (editor.commit()) legacy.edit().clear().commit()
    }

    private fun clearLegacyOAuthTransaction() {
        prefs.edit()
            .remove(LEGACY_PENDING_STATE)
            .remove(LEGACY_PENDING_VERIFIER)
            .remove(LEGACY_PENDING_CREATED_AT)
            .apply()
        appContext.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(LEGACY_PENDING_STATE)
            .remove(LEGACY_PENDING_VERIFIER)
            .remove(LEGACY_PENDING_CREATED_AT)
            .apply()
    }

    companion object {
        private const val LEGACY_PREFS_NAME = "cnb_auth"
        private const val PREFS_NAME = "cnb_auth_secure"
        private const val KEY_MIGRATED = "secure_storage_migrated"
        private const val KEY_ACCESS_TOKEN = "access_token"
        private const val KEY_REFRESH_TOKEN = "refresh_token"
        private const val KEY_EXPIRES_AT = "expires_at"
        private const val KEY_USER_JSON = "user_json"
        private const val LEGACY_PENDING_STATE = "oauth_pending_state"
        private const val LEGACY_PENDING_VERIFIER = "oauth_pending_verifier"
        private const val LEGACY_PENDING_CREATED_AT = "oauth_pending_created_at"

        private fun createEncryptedPreferences(context: Context): SharedPreferences {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                context,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }
    }
}
