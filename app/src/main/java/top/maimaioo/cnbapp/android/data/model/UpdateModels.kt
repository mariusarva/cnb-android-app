package top.maimaioo.cnbapp.android.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** 安装实例登记请求；邀请码只在此请求中出现。 */
@Serializable
data class InstallationRegistrationRequest(
    @SerialName("package_name") val packageName: String,
    @SerialName("version_code") val versionCode: Long,
    @SerialName("version_name") val versionName: String,
    val platform: String,
    val abi: String? = null,
    @SerialName("invitation_code") val invitationCode: String? = null,
) {
    override fun toString(): String = "InstallationRegistrationRequest(" +
        "packageName=$packageName, versionCode=$versionCode, platform=$platform, " +
        "invitationCode=${if (invitationCode == null) "null" else "[REDACTED]"})"
}

@Serializable
data class InstallationRegistrationResponse(
    val status: String = "",
    @SerialName("app_id") val appId: String = "",
    @SerialName("installation_status") val installationStatus: String = "",
    @SerialName("eligible_channels") val eligibleChannels: List<ChannelEligibility> = emptyList(),
    @SerialName("next_update_check_after") val nextUpdateCheckAfter: Long = 0L,
    @SerialName("server_time") val serverTime: String? = null,
)

@Serializable
data class ChannelEligibility(
    val channel: String,
    val source: String,
    @SerialName("expires_at") val expiresAt: String? = null,
)

@Serializable
data class UpdateCheckResponse(
    @SerialName("schema_version") val schemaVersion: Int = 0,
    @SerialName("app_id") val appId: String = "",
    @SerialName("package_name") val packageName: String = "",
    val platform: String = "",
    val channel: String = "",
    @SerialName("channel_eligible") val channelEligible: Boolean = false,
    @SerialName("current_version_code") val currentVersionCode: Long = 0L,
    @SerialName("minimum_supported_version_code") val minimumSupportedVersionCode: Long = 0L,
    val update: UpdatePayload = UpdatePayload(),
    @SerialName("server_time") val serverTime: String? = null,
)

@Serializable
data class UpdatePayload(
    val available: Boolean = false,
    val required: Boolean = false,
    val reason: String = "none",
    val release: ReleasePayload? = null,
)

@Serializable
data class ReleasePayload(
    @SerialName("release_id") val releaseId: String = "",
    @SerialName("version_code") val versionCode: Long = 0L,
    @SerialName("version_name") val versionName: String = "",
    @SerialName("published_at") val publishedAt: String? = null,
    val artifact: ArtifactPayload = ArtifactPayload(),
    val notes: String = "",
    @SerialName("certificate_sha256") val certificateSha256: List<String> = emptyList(),
)

@Serializable
data class ArtifactPayload(
    val url: String = "",
    @SerialName("size_bytes") val sizeBytes: Long = 0L,
    val sha256: String = "",
    @SerialName("content_type") val contentType: String = "",
)

data class UpdateInfo(
    val channel: String,
    val required: Boolean,
    val releaseId: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val releaseNotes: String,
    val downloadUrl: String,
    val sha256: String,
    val sizeBytes: Long,
    val contentType: String,
    val certificateSha256: Set<String>,
)
