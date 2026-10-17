package top.maimaioo.cnbapp.android.auth

import kotlinx.coroutines.flow.StateFlow

/** Auth-Service 账号凭据，仅用于其登记、资格、首页偏好同步与 Broker 撤销接口。 */
class StoredAccountSession(
    val token: String,
    val expiresAtMillis: Long,
    /** 仅用于本地校验会话与 CNB 凭据是否对应，不参与服务端协议。 */
    internal val credentialBinding: String? = null,
) {
    override fun toString(): String = "StoredAccountSession(redacted)"
}

/** 登录与退出改变代次，续期保持代次；调用方必须丢弃旧代次的在途结果。 */
interface AccountSessionProvider {
    val accountGeneration: StateFlow<Long>
    val isLoggedIn: Boolean
    suspend fun requireAccountSession(forceRefresh: Boolean = false): StoredAccountSession
}

/** 不携带服务器原始错误描述、响应 body 或凭据。 */
sealed class AccountSessionException(message: String) : IllegalStateException(message) {
    class SignedOut : AccountSessionException("账号已退出，请重新登录")
    class ProfileRequired : AccountSessionException("需要账号资料读取授权，请重新授权登录")
    class Unsupported : AccountSessionException("当前授权服务暂不支持账号验证")
    class Unavailable(val retryAfterSeconds: Long? = null) : AccountSessionException("账号验证暂时不可用，请稍后重试")
    class RateLimited(val retryAfterSeconds: Long) : AccountSessionException("账号验证请求过于频繁，请稍后重试")
}

/** OAuth 部分成功交付：CNB token 必须先保存，再处理账号会话结果。 */
sealed interface AccountSessionDelivery {
    class Available(val token: String, val expiresIn: Long) : AccountSessionDelivery {
        override fun toString(): String = "AccountSessionDelivery.Available(redacted)"
    }
    data class Failed(val error: AccountSessionDeliveryError, val retryAfterSeconds: Long? = null) : AccountSessionDelivery
    data object Unsupported : AccountSessionDelivery
}

enum class AccountSessionDeliveryError { PROFILE_REQUIRED, UNAVAILABLE }

/** 退出时捕获的旧凭据快照，异步撤销不得修改随后登录的新凭据。 */
class RevocationSnapshot internal constructor(
    internal val accessToken: String?,
    internal val refreshToken: String?,
    internal val accountSessionToken: String?,
) {
    override fun toString(): String = "RevocationSnapshot(redacted)"
}
