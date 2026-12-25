package top.maimaioo.cnbapp.android.repository

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.data.model.CnbRelease
import top.maimaioo.cnbapp.android.data.model.UpdateInfo
import java.util.Locale

/** 固定从 CNB 仓库 Releases 检查本应用更新，不走 App Service 通道与 Alpha 资格。 */
class CnbUpdateSource(
    private val releasesProvider: suspend () -> List<CnbRelease>,
    private val currentVersionCode: Long,
    private val packageName: String,
    private val currentCertificates: Set<String>,
) {
    suspend fun check(): UpdateCheckResult {
        val list = releasesProvider()
        if (list.isEmpty()) return UpdateCheckResult.UpToDate(CHANNEL, setOf(CHANNEL))

        val nonDraft = list.filter { !it.draft }
        val nonPrerelease = nonDraft.filter { !it.prerelease }
        val candidates = (if (nonPrerelease.isNotEmpty()) nonPrerelease else nonDraft)
            .filter { release -> release.assets.any { it.name.endsWith(".apk", ignoreCase = true) } }
        if (candidates.isEmpty()) throw InvalidUpdateManifestException()

        // 版本最高优先；无法解析 SemVer 的 tag 排最后（全部不可解析时稳定保留列表第一条）。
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

        val asset = release.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) }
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

        val rawLink = asset.downloadLink?.trim().orEmpty()
            .ifBlank { asset.path?.trim().orEmpty() }
        val downloadUrl = if (rawLink.startsWith("/")) {
            BuildConfig.CNB_WEB_BASE_URL.trimEnd('/') + rawLink
        } else {
            rawLink
        }
        val url = downloadUrl.toHttpUrlOrNull() ?: throw InvalidUpdateManifestException()

        val assetHash = asset.hashValue.orEmpty().filterNot(Char::isWhitespace).lowercase(Locale.ROOT)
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
            releaseId = release.id.ifBlank { release.tagName },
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
        val match = SEMVER_PATTERN.find(tag) ?: return null
        val major = match.groupValues[1].toLongOrNull() ?: return null
        val minor = match.groupValues[2].toLongOrNull() ?: return null
        val patch = match.groupValues[3].toLongOrNull() ?: return null
        return Triple(major, minor, patch)
    }

    private companion object {
        const val CHANNEL = "cnb"
        val SEMVER_PATTERN = Regex("""[vV]?(\d+)\.(\d+)\.(\d+)""")
        val VERSION_CODE_PATTERN = Regex("(?i)version[_ ]?code\\s*[:=]\\s*(\\d{5,})")
        val SHA256_BODY_PATTERN = Regex("(?i)sha256[:= ]+([0-9a-fA-F]{64})")
        val SHA256_PATTERN = Regex("[0-9a-f]{64}")
    }
}
