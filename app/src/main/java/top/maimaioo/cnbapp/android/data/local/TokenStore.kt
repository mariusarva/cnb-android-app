package top.maimaioo.cnbapp.android.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.security.MessageDigest

interface OAuthCredentialStore {
    var accessToken: String?
    var refreshToken: String?
    var expiresAtMillis: Long

    fun savePendingAuthorization(state: String, verifier: String, createdAtMillis: Long)
    fun consumePendingAuthorization(
        state: String,
        nowMillis: Long,
        maxAgeMillis: Long
    ): PendingAuthorizationResult

    fun clearPendingAuthorization()
    fun clearCredentials()
    fun clear()
}

sealed interface PendingAuthorizationResult {
    data class Accepted(val verifier: String) : PendingAuthorizationResult
    data class Rejected(val reason: Reason) : PendingAuthorizationResult

    enum class Reason {
        NO_PENDING_REQUEST,
        EXPIRED,
        STATE_MISMATCH,
        INVALID_TRANSACTION,
    }
}

/** Encrypted storage for credentials and the one-time OAuth transaction. */
class TokenStore(context: Context) : OAuthCredentialStore {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = createEncryptedPreferences(appContext)
    private val _sessionInvalidated = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val sessionInvalidated = _sessionInvalidated.asSharedFlow()

    init {
        migrateLegacyPreferences()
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

    override fun savePendingAuthorization(state: String, verifier: String, createdAtMillis: Long) {
        check(
            prefs.edit()
                .putString(KEY_PENDING_STATE, state)
                .putString(KEY_PENDING_VERIFIER, verifier)
                .putLong(KEY_PENDING_CREATED_AT, createdAtMillis)
                .commit()
        ) { "Unable to persist OAuth authorization state" }
    }

    override fun consumePendingAuthorization(
        state: String,
        nowMillis: Long,
        maxAgeMillis: Long
    ): PendingAuthorizationResult = synchronized(this) {
        val savedState = prefs.getString(KEY_PENDING_STATE, null)
        val verifier = prefs.getString(KEY_PENDING_VERIFIER, null)
        val createdAt = prefs.getLong(KEY_PENDING_CREATED_AT, 0L)

        if (savedState.isNullOrBlank() || verifier.isNullOrBlank() || createdAt <= 0L) {
            clearPendingAuthorization()
            return@synchronized PendingAuthorizationResult.Rejected(
                PendingAuthorizationResult.Reason.NO_PENDING_REQUEST
            )
        }

        val age = nowMillis - createdAt
        if (age < 0L || age > maxAgeMillis) {
            clearPendingAuthorization()
            return@synchronized PendingAuthorizationResult.Rejected(
                PendingAuthorizationResult.Reason.EXPIRED
            )
        }

        val matches = MessageDigest.isEqual(
            savedState.toByteArray(Charsets.UTF_8),
            state.toByteArray(Charsets.UTF_8)
        )
        if (!matches) {
            return@synchronized PendingAuthorizationResult.Rejected(
                PendingAuthorizationResult.Reason.STATE_MISMATCH
            )
        }

        check(
            prefs.edit()
                .remove(KEY_PENDING_STATE)
                .remove(KEY_PENDING_VERIFIER)
                .remove(KEY_PENDING_CREATED_AT)
                .commit()
        ) { "Unable to consume OAuth authorization state" }
        PendingAuthorizationResult.Accepted(verifier)
    }

    override fun clearPendingAuthorization() {
        prefs.edit()
            .remove(KEY_PENDING_STATE)
            .remove(KEY_PENDING_VERIFIER)
            .remove(KEY_PENDING_CREATED_AT)
            .apply()
    }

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
        val editor = prefs.edit().putBoolean(KEY_MIGRATED, true)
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

    companion object {
        private const val LEGACY_PREFS_NAME = "cnb_auth"
        private const val PREFS_NAME = "cnb_auth_secure"
        private const val KEY_MIGRATED = "secure_storage_migrated"
        private const val KEY_ACCESS_TOKEN = "access_token"
        private const val KEY_REFRESH_TOKEN = "refresh_token"
        private const val KEY_EXPIRES_AT = "expires_at"
        private const val KEY_USER_JSON = "user_json"
        private const val KEY_PENDING_STATE = "oauth_pending_state"
        private const val KEY_PENDING_VERIFIER = "oauth_pending_verifier"
        private const val KEY_PENDING_CREATED_AT = "oauth_pending_created_at"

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
