package top.maimaioo.cnbapp.android.utils

import java.net.URI

/** 只允许可以交给浏览器的链接；正文中的脚本、本地文件与任意 Intent 不参与导航。 */
fun resolveContentLink(value: String, repoPath: String? = null): String? = runCatching {
    val reference = URI(value.trim().replace(" ", "%20"))
    val base = URI(if (repoPath.isNullOrBlank()) "https://cnb.cool/" else "https://cnb.cool/${repoPath.trim('/')}/")
    // CNB 编辑器省略仓库前缀：/-/imgs、/-/files 等路径相对于仓库，而非站点根目录。
    val scopedReference = if (!repoPath.isNullOrBlank() && !reference.isAbsolute && reference.rawAuthority == null &&
        reference.rawPath?.startsWith("/-/") == true) URI(".${reference.toASCIIString()}") else reference
    val resolved = base.resolve(scopedReference).normalize()
    when (resolved.scheme?.lowercase()) {
        "https", "http" -> resolved.takeIf { !it.host.isNullOrBlank() && it.userInfo == null }?.toASCIIString()
        "mailto" -> resolved.toASCIIString()
        else -> null
    }
}.getOrNull()

/** Issue/PR 图片走官方二进制 API；网页地址可能返回 HTML 或依赖浏览器 Cookie。 */
fun resolveContentImageLink(value: String, repoPath: String? = null): String? {
    var resolved = resolveContentLink(value, repoPath) ?: return null
    var uri = URI(resolved)
    val cnbWeb = uri.scheme == "https" && uri.host == "cnb.cool" && (uri.port == -1 || uri.port == 443)
    if (!cnbWeb) return resolved
    // 兼容旧版 App 将仓库相对图片误写成站点根目录绝对地址的评论。
    if (!repoPath.isNullOrBlank() && uri.rawPath.startsWith("/-/imgs/")) {
        resolved = resolveContentLink(resolved.substringAfter(uri.rawAuthority), repoPath) ?: return null
        uri = URI(resolved)
    }
    return if (uri.rawPath.contains("/-/imgs/") && !uri.rawPath.startsWith("/-/imgs/")) {
        "https://api.cnb.cool" + resolved.substringAfter(uri.rawAuthority)
    } else resolved
}

/** CNB 站内附件才携带账号凭据，外链图片和预签名存储地址不携带 CNB Token。 */
fun isAuthenticatedContentUrl(value: String): Boolean = runCatching {
    val uri = URI(value)
    uri.scheme == "https" && uri.userInfo == null && (uri.port == -1 || uri.port == 443) &&
        (uri.host == "api.cnb.cool" ||
            (uri.host == "cnb.cool" && (uri.path.contains("/-/assets/") ||
                uri.path.startsWith("/-/imgs/") || uri.path.startsWith("/-/files/"))))
}.getOrDefault(false)
