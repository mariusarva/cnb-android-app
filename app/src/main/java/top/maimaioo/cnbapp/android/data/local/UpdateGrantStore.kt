package top.maimaioo.cnbapp.android.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

interface UpdateGrantStore {
    var grantToken: String?
    fun clear()
}

/** Stores the short-lived update-channel grant separately from CNB credentials. */
class EncryptedUpdateGrantStore(context: Context) : UpdateGrantStore {

    private val preferences: SharedPreferences = EncryptedSharedPreferences.create(
        context.applicationContext,
        PREFS_NAME,
        MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    override var grantToken: String?
        get() = preferences.getString(KEY_GRANT_TOKEN, null)
        set(value) {
            preferences.edit().putString(KEY_GRANT_TOKEN, value).apply()
        }

    override fun clear() {
        preferences.edit().clear().apply()
    }

    private companion object {
        const val PREFS_NAME = "cnb_update_access"
        const val KEY_GRANT_TOKEN = "grant_token"
    }
}
