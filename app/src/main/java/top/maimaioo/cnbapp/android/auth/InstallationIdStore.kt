package top.maimaioo.cnbapp.android.auth

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import android.util.Base64
import java.security.SecureRandom

interface InstallationIdProvider {
    fun getOrCreate(): String
}

internal object InstallationIdGenerator {
    private val pattern = Regex("^[A-Za-z0-9._~-]{16,128}$")

    fun generate(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(24)
        random.nextBytes(bytes)
        return Base64.encodeToString(
            bytes,
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        )
    }

    fun isValid(value: String): Boolean = pattern.matches(value)
}

/** 每次安装首次使用时生成并加密保存的公开限流维度。 */
class InstallationIdStore(context: Context) : InstallationIdProvider {

    private val preferences: SharedPreferences

    init {
        val appContext = context.applicationContext
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        preferences = EncryptedSharedPreferences.create(
            appContext,
            "cnb_installation_identity",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    @Synchronized
    override fun getOrCreate(): String {
        preferences.getString(KEY_INSTALLATION_ID, null)
            ?.takeIf { InstallationIdGenerator.isValid(it) }
            ?.let { return it }

        val generated = InstallationIdGenerator.generate()
        check(preferences.edit().putString(KEY_INSTALLATION_ID, generated).commit()) {
            "Unable to persist installation identity"
        }
        return generated
    }

    private companion object {
        const val KEY_INSTALLATION_ID = "installation_id"
    }
}
