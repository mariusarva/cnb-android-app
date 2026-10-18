package top.maimaioo.cnbapp.android.utils

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

internal sealed interface HtmlAttachmentPart {
    data class Text(val value: String, val link: String? = null) : HtmlAttachmentPart
    data class Image(val source: String, val alt: String) : HtmlAttachmentPart
}

/** CNB 编辑器生成 img/a 附件引用；只提取静态属性，其他 HTML 交回纯文本展示。 */
internal fun htmlAttachmentParts(source: String): List<HtmlAttachmentPart>? {
    val body = Jsoup.parseBodyFragment(source).body()
    if (source.isNotBlank() && body.childNodes().isEmpty()) return null
    var supported = true
    fun parts(element: Element, link: String? = null): List<HtmlAttachmentPart> = buildList {
        for (node in element.childNodes()) when (node) {
            is TextNode -> add(HtmlAttachmentPart.Text(node.wholeText, link))
            is Element -> when (node.normalName()) {
                "img" -> {
                    val src = node.attr("src")
                    if (src.isBlank()) supported = false
                    else add(HtmlAttachmentPart.Image(src, node.attr("alt")))
                }
                "a" -> {
                    val href = node.attr("href")
                    if (href.isBlank()) supported = false
                    else addAll(parts(node, href))
                }
                "br" -> add(HtmlAttachmentPart.Text("\n", link))
                else -> supported = false
            }
            else -> supported = false
        }
    }
    return parts(body).takeIf { supported }
}

/** 上传返回值必须是一条完整的图片或文件引用，不能把任意 HTML 当作 URL。 */
internal fun htmlAttachmentDestination(source: String): String? {
    val parts = htmlAttachmentParts(source) ?: return null
    val meaningful = parts.filterNot { it is HtmlAttachmentPart.Text && it.value.isBlank() }
    return when (val part = meaningful.singleOrNull()) {
        is HtmlAttachmentPart.Image -> part.source
        is HtmlAttachmentPart.Text -> part.link
        else -> null
    }
}

/** CommonMark 会把行内 a 的起止标签拆开，保留其中的 href 供后续文字使用。 */
internal fun htmlAttachmentOpeningLink(source: String): String? {
    if (!source.trimStart().startsWith("<a", ignoreCase = true) || source.contains("</", ignoreCase = true)) return null
    val body = Jsoup.parseBodyFragment(source).body()
    val anchor = body.children().singleOrNull()?.takeIf { it.normalName() == "a" } ?: return null
    return anchor.attr("href").takeIf(String::isNotBlank)
}
