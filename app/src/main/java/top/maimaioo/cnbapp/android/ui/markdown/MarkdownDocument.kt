package top.maimaioo.cnbapp.android.ui.markdown

import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.node.*
import org.commonmark.parser.Parser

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
    parent.children().flatMap { node ->
        when (node) {
            is Text -> listOf(MarkdownInline.Text(node.literal, style))
            is Code -> listOf(MarkdownInline.Text(node.literal, style.copy(code = true)))
            is SoftLineBreak -> listOf(MarkdownInline.Text("\n", style))
            is HardLineBreak -> listOf(MarkdownInline.Text("\n", style))
            is Image -> listOf(MarkdownInline.Image(node.destination, markdownPlainText(node)))
            is StrongEmphasis -> markdownInlines(node, style.copy(bold = true))
            is Emphasis -> markdownInlines(node, style.copy(italic = true))
            is Strikethrough -> markdownInlines(node, style.copy(strike = true))
            is Link -> markdownInlines(node, style.copy(link = node.destination))
            is HtmlInline -> listOf(MarkdownInline.Text(node.literal, style))
            else -> markdownInlines(node, style)
        }
    }

private fun markdownPlainText(node: Node): String = node.children().joinToString("") {
    when (it) {
        is Text -> it.literal
        is Code -> it.literal
        else -> markdownPlainText(it)
    }
}
