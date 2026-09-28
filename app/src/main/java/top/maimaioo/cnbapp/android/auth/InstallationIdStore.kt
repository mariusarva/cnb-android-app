package top.maimaioo.cnbapp.android.auth

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.SecureRandom

interface InstallationIdProvider {
    fun getOrCreate(): String
}

interface AlphaInvitationProvider {
    fun getAlphaInvitation(): String?
    fun saveAlphaInvitation(value: String)
    fun clearAlphaInvitation()
}

internal object InstallationIdGenerator {
    private val pattern = Regex("^[A-Za-z0-9._~-]{16,128}$")

    fun generate(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(24)
        random.nextBytes(bytes)
        return encodeUrlSafe(bytes)
    }

    fun isValid(value: String): Boolean = pattern.matches(value)

    // 保持生成逻辑可在 JVM 单元测试运行，不依赖 Android 的 Base64 stub。
    private fun encodeUrlSafe(bytes: ByteArray): String {
        val output = StringBuilder((bytes.size * 8 + 5) / 6)
        var accumulator = 0
        var bitCount = 0
        for (byte in bytes) {
            accumulator = (accumulator shl 8) or (byte.toInt() and 0xff)
            bitCount += 8
            while (bitCount >= 6) {
                bitCount -= 6
                output.append(BASE64_ALPHABET[(accumulator shr bitCount) and 0x3f])
            }
            accumulator = if (bitCount == 0) 0 else accumulator and ((1 shl bitCount) - 1)
        }
        if (bitCount > 0) {
            output.append(BASE64_ALPHABET[(accumulator shl (6 - bitCount)) and 0x3f])
        }
        return output.toString()
    }

    private const val BASE64_ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
}

/** 每次安装首次使用时生成并加密保存的公开限流维度。 */
class InstallationIdStore(context: Context) : InstallationIdProvider, AlphaInvitationProvider {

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

    @Synchronized
    override fun getAlphaInvitation(): String? = preferences.getString(KEY_ALPHA_INVITATION, null)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    @Synchronized
    override fun saveAlphaInvitation(value: String) {
        val normalized = value.trim()
        require(normalized.length in 8..128) { "Invalid Alpha invitation length" }
        check(preferences.edit().putString(KEY_ALPHA_INVITATION, normalized).commit()) {
            "Unable to persist Alpha invitation"
        }
    }

    @Synchronized
    override fun clearAlphaInvitation() {
        check(preferences.edit().remove(KEY_ALPHA_INVITATION).commit()) {
            "Unable to clear Alpha invitation"
        }
    }

    private companion object {
        const val KEY_INSTALLATION_ID = "installation_id"
        const val KEY_ALPHA_INVITATION = "alpha_invitation"
    }
}
