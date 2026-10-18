package top.maimaioo.cnbapp.android.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

data class CommentAttachmentTarget(val repoPath: String, val number: Int, val pullRequest: Boolean = false)

@Serializable
data class IssueAttachmentRequest(val name: String, val size: Long, @SerialName("content_type") val contentType: String)

@Serializable
data class IssueAttachmentUpload(
    @SerialName("upload_url") val uploadUrl: String,
    @SerialName("asset_link") val assetLink: String,
) {
    override fun toString() = "IssueAttachmentUpload([REDACTED])"
}

@Serializable
data class FileAttachmentRequest(val name: String, val size: Long, val ext: Map<String, String> = emptyMap())

@Serializable
data class FileAttachmentUpload(@SerialName("upload_url") val uploadUrl: String, val assets: FileAttachmentAsset) {
    override fun toString() = "FileAttachmentUpload([REDACTED])"
}

@Serializable
data class FileAttachmentAsset(val path: String, @SerialName("content_type") val contentType: String? = null)

data class PreparedCommentAttachment(val uploadUrl: String, val assetLink: String) {
    override fun toString() = "PreparedCommentAttachment([REDACTED])"
}
