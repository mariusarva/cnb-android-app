package top.maimaioo.cnbapp.android.ui.markdown

import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.task.list.items.TaskListItemMarker
import org.commonmark.node.*
import org.junit.Assert.*
import org.junit.Test

class MarkdownDocumentTest {
    @Test
    fun releaseNotesAndDiscussionBodiesPreserveBlockSemantics() {
        val document = MarkdownDocument.parse("""
            # 版本说明

            > 引用

            - [x] 已完成
            - [ ] 待处理

            | 功能 | 状态 |
            | --- | --- |
            | 图片 | 支持 |

            ```kotlin
            println("hello")
            ```
        """.trimIndent())
        val nodes = descendants(document)
        assertEquals("版本说明", (nodes.filterIsInstance<Heading>().single().firstChild as Text).literal)
        assertEquals(listOf(true, false), nodes.filterIsInstance<TaskListItemMarker>().map { it.isChecked })
        assertEquals(1, nodes.filterIsInstance<TableBlock>().size)
        assertEquals(1, nodes.filterIsInstance<BlockQuote>().size)
        assertEquals("kotlin", nodes.filterIsInstance<FencedCodeBlock>().single().info)
    }

    @Test
    fun imagesPreserveTextOrderAndNestedLinkFormatting() {
        val paragraph = MarkdownDocument.parse("前文 **[强调链接](https://example.com)** ![示例 *图片*](/org/repo/-/assets/image.png) ~~后文~~").firstChild
        val parts = markdownInlines(paragraph)
        assertEquals("前文 ", (parts.first() as MarkdownInline.Text).value)
        val link = parts.filterIsInstance<MarkdownInline.Text>().first { it.style.link != null }
        assertTrue(link.style.bold)
        assertEquals("https://example.com", link.style.link)
        assertEquals(MarkdownInline.Image("/org/repo/-/assets/image.png", "示例 图片"), parts.filterIsInstance<MarkdownInline.Image>().single())
        assertTrue((parts.last() as MarkdownInline.Text).style.strike)
    }

    @Test
    fun htmlIsKeptAsTextAndNeverExecuted() {
        val parts = markdownInlines(MarkdownDocument.parse("说明 <script>alert(1)</script>").firstChild)
        assertTrue(parts.filterIsInstance<MarkdownInline.Text>().joinToString("") { it.value }.contains("<script>"))
    }

    private fun descendants(node: Node): List<Node> = node.children().flatMap { listOf(it) + descendants(it) }
}
