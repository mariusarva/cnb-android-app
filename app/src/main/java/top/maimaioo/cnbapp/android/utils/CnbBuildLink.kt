package top.maimaioo.cnbapp.android.utils

import java.net.URI

data class CnbBuildTarget(val repoPath: String, val sn: String)

/** 从官方构建链接读取实际仓库与构建号，供应用内导航使用；查询参数与片段不参与路由。 */
fun parseCnbBuildTarget(value: String?): CnbBuildTarget? = runCatching {
    val uri = URI(value?.trim()?.takeIf(String::isNotBlank) ?: return@runCatching null)
    if (!uri.scheme.equals("https", ignoreCase = true) || !uri.host.equals("cnb.cool", ignoreCase = true) ||
        uri.userInfo != null || (uri.port != -1 && uri.port != 443)
    ) return@runCatching null

    val path = uri.path ?: return@runCatching null
    val marker = "/-/build/logs/"
    val markerIndex = path.indexOf(marker)
    if (!path.startsWith('/') || markerIndex < 1) return@runCatching null
    val repoPath = path.substring(1, markerIndex)
    val sn = path.substring(markerIndex + marker.length)
    val segments = repoPath.split('/')
    if (segments.size < 2 || segments.any { !isBuildPathSegment(it) } || !isBuildPathSegment(sn)) return@runCatching null
    CnbBuildTarget(repoPath, sn)
}.getOrNull()

private fun isBuildPathSegment(value: String): Boolean = value.isNotBlank() && value !in listOf(".", "..", "-") &&
    value.none { it == '/' || it == '\\' || it.isISOControl() }
