package top.maimaioo.cnbapp.android.utils

import java.net.URI

/** 只允许可以交给浏览器的链接；正文中的脚本、本地文件与任意 Intent 不参与导航。 */
fun resolveContentLink(value: String, repoPath: String? = null): String? = runCatching {
    val reference = URI(value.trim().replace(" ", "%20"))
    val base = URI(if (repoPath.isNullOrBlank()) "https://cnb.cool/" else "https://cnb.cool/${repoPath.trim('/')}/")
    val resolved = base.resolve(reference).normalize()
    when (resolved.scheme?.lowercase()) {
        "https", "http" -> resolved.takeIf { !it.host.isNullOrBlank() && it.userInfo == null }?.toASCIIString()
        "mailto" -> resolved.toASCIIString()
        else -> null
    }
}.getOrNull()

/** CNB 站内附件才携带账号凭据，外链图片和预签名存储地址不携带 CNB Token。 */
fun isAuthenticatedContentUrl(value: String): Boolean = runCatching {
    val uri = URI(value)
    uri.scheme == "https" && uri.userInfo == null && (uri.port == -1 || uri.port == 443) &&
        (uri.host == "api.cnb.cool" ||
            (uri.host == "cnb.cool" && (uri.path.contains("/-/assets/") ||
                uri.path.startsWith("/-/imgs/") || uri.path.startsWith("/-/files/"))))
}.getOrDefault(false)
