package top.maimaioo.cnbapp.android.ui.markdown

import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.node.*
import org.commonmark.parser.Parser
import top.maimaioo.cnbapp.android.utils.HtmlAttachmentPart
import top.maimaioo.cnbapp.android.utils.htmlAttachmentOpeningLink
import top.maimaioo.cnbapp.android.utils.htmlAttachmentParts

/** 保留标准 Markdown 语义，由共享 UI 渲染，禁止用正则替代嵌套语法解析。 */
internal object MarkdownDocument {
    private val parser = Parser.builder().extensions(listOf(
        TablesExtension.create(), StrikethroughExtension.create(), TaskListItemsExtension.create(),
    )).build()

    fun parse(source: String): Node = parser.parse(source)
}

internal fun Node.children(): List<Node> = buildList {
    var child = firstChild
    while (child != null) {
        add(child)
        child = child.next
    }
}

internal data class InlineStyle(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val strike: Boolean = false,
    val code: Boolean = false,
    val link: String? = null,
)

internal sealed interface MarkdownInline {
    data class Text(val value: String, val style: InlineStyle) : MarkdownInline
    data class Image(val destination: String, val alt: String) : MarkdownInline
}

/** 图片分成独立布局，避免长图挤在文字行高内；前后文字仍保留强调与链接。 */
internal fun markdownInlines(parent: Node, style: InlineStyle = InlineStyle()): List<MarkdownInline> =
    buildList {
        var htmlLink: String? = null
        parent.children().forEach { node ->
            val currentStyle = if (htmlLink != null) style.copy(link = htmlLink) else style
            val parts = when (node) {
                is Text -> listOf(MarkdownInline.Text(node.literal, currentStyle))
                is Code -> listOf(MarkdownInline.Text(node.literal, currentStyle.copy(code = true)))
                is SoftLineBreak -> listOf(MarkdownInline.Text("\n", currentStyle))
                is HardLineBreak -> listOf(MarkdownInline.Text("\n", currentStyle))
                is Image -> listOf(MarkdownInline.Image(node.destination, markdownPlainText(node)))
                is StrongEmphasis -> markdownInlines(node, currentStyle.copy(bold = true))
                is Emphasis -> markdownInlines(node, currentStyle.copy(italic = true))
                is Strikethrough -> markdownInlines(node, currentStyle.copy(strike = true))
                is Link -> markdownInlines(node, currentStyle.copy(link = node.destination))
                is HtmlInline -> {
                    val openingLink = htmlAttachmentOpeningLink(node.literal)
                    when {
                        node.literal.trim().equals("</a>", ignoreCase = true) && htmlLink != null -> {
                            htmlLink = null
                            emptyList()
                        }
                        openingLink != null -> {
                            htmlLink = openingLink
                            emptyList()
                        }
                        else -> markdownHtmlInlines(node.literal, currentStyle)
                    }
                }
                else -> markdownInlines(node, currentStyle)
            }
            addAll(parts)
        }
    }

internal fun markdownHtmlInlines(source: String, style: InlineStyle = InlineStyle()): List<MarkdownInline> =
    htmlAttachmentParts(source)?.map { part -> when (part) {
        is HtmlAttachmentPart.Image -> MarkdownInline.Image(part.source, part.alt)
        is HtmlAttachmentPart.Text -> MarkdownInline.Text(part.value, style.copy(link = part.link ?: style.link))
    } } ?: listOf(MarkdownInline.Text(source, style))

private fun markdownPlainText(node: Node): String = node.children().joinToString("") {
    when (it) {
        is Text -> it.literal
        is Code -> it.literal
        else -> markdownPlainText(it)
    }
}
