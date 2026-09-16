package top.maimaioo.cnbapp.android.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** 请求更新服务检查稳定版或邀请码授权的测试版。 */
@Serializable
data class UpdateCheckRequest(
    @SerialName("package_name") val packageName: String,
    @SerialName("version_code") val versionCode: Int,
    val platform: String = "android",
    @SerialName("invite_code") val inviteCode: String? = null,
)

/** auth.maimaioo.top 返回的更新清单。 */
@Serializable
data class UpdateCheckResponse(
    val available: Boolean = false,
    val channel: String = "stable",
    @SerialName("grant_token") val grantToken: String? = null,
    @SerialName("grant_expires_at") val grantExpiresAt: String? = null,
    @SerialName("version_name") val versionName: String? = null,
    @SerialName("version_code") val versionCode: Int = 0,
    @SerialName("release_name") val releaseName: String? = null,
    @SerialName("release_notes") val releaseNotes: String? = null,
    @SerialName("download_url") val downloadUrl: String? = null,
    val sha256: String? = null,
    val size: Long = 0L,
)

data class UpdateInfo(
    val channel: String,
    val versionName: String,
    val versionCode: Int,
    val releaseName: String,
    val releaseNotes: String,
    val downloadUrl: String,
    val sha256: String,
    val size: Long,
)
