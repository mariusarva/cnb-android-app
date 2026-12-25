package top.maimaioo.cnbapp.android.repository

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import top.maimaioo.cnbapp.android.data.model.UpdateInfo
import java.io.IOException
import java.util.Locale

@Serializable
data class GithubReleaseDto(
    val id: Long = 0,
    @SerialName("tag_name") val tagName: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val body: String? = null,
    val assets: List<GithubAssetDto> = emptyList(),
)

@Serializable
data class GithubAssetDto(
    val id: Long = 0,
    val name: String = "",
    val size: Long = 0,
    val state: String? = null,
    val digest: String? = null,
    @SerialName("browser_download_url") val browserDownloadUrl: String? = null,
)

class GithubUpdateHttpException(val statusCode: Int) : IOException("GitHub release HTTP $statusCode")

/** 从 GitHub 仓库 Releases 检查本应用更新，无需登录 token（公开仓库匿名 API）。 */
class GithubUpdateSource(
    private val fetchJson: suspend () -> String,
    private val currentVersionCode: Long,
    private val packageName: String,
    private val currentCertificates: Set<String>,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun check(): UpdateCheckResult {
        val list = json.decodeFromString<List<GithubReleaseDto>>(fetchJson())
        if (list.isEmpty()) return UpdateCheckResult.UpToDate(CHANNEL, setOf(CHANNEL))

        val nonDraft = list.filter { !it.draft }
        val nonPrerelease = nonDraft.filter { !it.prerelease }
        val candidates = (if (nonPrerelease.isNotEmpty()) nonPrerelease else nonDraft)
            .filter { r -> r.assets.any { a -> a.name.endsWith(".apk", ignoreCase = true) && (a.state == null || a.state == "uploaded") } }
        if (candidates.isEmpty()) throw InvalidUpdateManifestException()

        val release = candidates.sortedWith { a, b ->
            val va = parseSemVer(a.tagName)
            val vb = parseSemVer(b.tagName)
            when {
                va == null && vb == null -> 0
                va == null -> 1
                vb == null -> -1
                else -> vb.first.compareTo(va.first).takeIf { it != 0 }
                    ?: vb.second.compareTo(va.second).takeIf { it != 0 }
                    ?: vb.third.compareTo(va.third)
            }
        }.first()

        val asset = release.assets.firstOrNull { a -> a.name.endsWith(".apk", ignoreCase = true) && (a.state == null || a.state == "uploaded") }
            ?: throw InvalidUpdateManifestException()
        val versionName = release.tagName.removePrefix("v").removePrefix("V")
        if (versionName.isBlank()) throw InvalidUpdateManifestException()

        val body = release.body.orEmpty()
        val versionCode = VERSION_CODE_PATTERN.find(body)?.groupValues?.get(1)?.toLongOrNull()
            ?: parseSemVer(release.tagName)?.let { (major, minor, patch) ->
                major * 1_000_000L + minor * 100_000L + patch
            }
            ?: throw InvalidUpdateManifestException()
        if (versionCode <= currentVersionCode) {
            return UpdateCheckResult.UpToDate(CHANNEL, setOf(CHANNEL))
        }

        val downloadUrl = asset.browserDownloadUrl?.trim().orEmpty()
        val url = downloadUrl.toHttpUrlOrNull() ?: throw InvalidUpdateManifestException()
        val assetHash = asset.digest?.trim()
            ?.takeIf { it.startsWith("sha256:", ignoreCase = true) }
            ?.substring(7)?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val sha256 = if (assetHash.isNotEmpty()) assetHash else {
            SHA256_BODY_PATTERN.find(body)?.groupValues?.get(1).orEmpty().lowercase(Locale.ROOT)
        }
        val certificates = currentCertificates
            .map { it.replace(":", "").trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .toSet()

        if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            asset.size <= 0L || !sha256.matches(SHA256_PATTERN) ||
            certificates.isEmpty() || certificates.any { !it.matches(SHA256_PATTERN) }
        ) {
            throw InvalidUpdateManifestException()
        }

        val info = UpdateInfo(
            channel = CHANNEL,
            required = false,
            releaseId = release.id.toString(),
            packageName = packageName,
            versionName = versionName,
            versionCode = versionCode,
            releaseNotes = body,
            downloadUrl = url.toString(),
            sha256 = sha256,
            sizeBytes = asset.size,
            contentType = "application/vnd.android.package-archive",
            certificateSha256 = certificates,
        )
        return UpdateCheckResult.Available(info, setOf(CHANNEL))
    }

    private fun parseSemVer(tag: String): Triple<Long, Long, Long>? {
        val m = SEMVER_PATTERN.find(tag) ?: return null
        val a = m.groupValues[1].toLongOrNull() ?: return null
        val b = m.groupValues[2].toLongOrNull() ?: return null
        val c = m.groupValues[3].toLongOrNull() ?: return null
        return Triple(a, b, c)
    }

    private companion object {
        const val CHANNEL = "github"
        val SEMVER_PATTERN = Regex("""[vV]?(\d+)\.(\d+)\.(\d+)""")
        val VERSION_CODE_PATTERN = Regex("(?i)version[_ ]?code\\s*[:=]\\s*(\\d{5,})")
        val SHA256_BODY_PATTERN = Regex("(?i)sha256[:= ]+([0-9a-fA-F]{64})")
        val SHA256_PATTERN = Regex("[0-9a-f]{64}")
    }
}
