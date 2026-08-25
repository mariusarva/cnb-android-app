package club.sshnuke.cnbapp.data.local

import android.content.Context
import android.content.SharedPreferences

/**
 * 令牌存储：使用 SharedPreferences 持久化 OAuth access_token / refresh_token。
 * 生产环境可替换为 EncryptedSharedPreferences 加强安全。
 */
class TokenStore(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("cnb_auth", Context.MODE_PRIVATE)

    var accessToken: String?
        get() = prefs.getString(KEY_ACCESS_TOKEN, null)
        set(value) {
            prefs.edit().putString(KEY_ACCESS_TOKEN, value).apply()
        }

    var refreshToken: String?
        get() = prefs.getString(KEY_REFRESH_TOKEN, null)
        set(value) {
            prefs.edit().putString(KEY_REFRESH_TOKEN, value).apply()
        }

    var expiresAt: Long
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

    fun clear() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val KEY_ACCESS_TOKEN = "access_token"
        private const val KEY_REFRESH_TOKEN = "refresh_token"
        private const val KEY_EXPIRES_AT = "expires_at"
        private const val KEY_USER_JSON = "user_json"
    }
}
