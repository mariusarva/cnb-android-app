package top.maimaioo.cnbapp.android.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class CnbRelease(
    val id: String = "",
    @SerialName("tag_name") val tagName: String = "",
    @SerialName("tag_commitish") val tagCommitish: String? = null,
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("is_latest") val isLatest: Boolean = false,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("published_at") val publishedAt: String? = null,
    val assets: List<CnbReleaseAsset> = emptyList(),
)

@Serializable
data class CnbReleaseAsset(
    val id: String = "",
    val name: String = "",
    val size: Long = 0,
    val url: String? = null,
    @SerialName("browser_download_url") val browserDownloadUrl: String? = null,
    @SerialName("brower_download_url") val browerDownloadUrl: String? = null,
    val path: String? = null,
    @SerialName("content_type") val contentType: String? = null,
    @SerialName("hash_algo") val hashAlgo: String? = null,
    @SerialName("hash_value") val hashValue: String? = null,
) {
    val downloadLink: String?
        get() = browserDownloadUrl?.takeIf { it.isNotBlank() }
            ?: browerDownloadUrl?.takeIf { it.isNotBlank() }
            ?: url?.takeIf { it.isNotBlank() }
}
