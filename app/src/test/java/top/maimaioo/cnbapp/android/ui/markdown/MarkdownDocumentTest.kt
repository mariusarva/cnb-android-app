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

    @Test
    fun cnbUploadedImagesWorkAsBlocksAndInsideFormattedParagraphs() {
        val html = """<img src="/-/imgs/issues/123/image.png?x=1&amp;y=2" class="cnb-md-image__upload" alt="测试图片" />"""
        val document = MarkdownDocument.parse(html)
        assertTrue(document.firstChild is HtmlBlock)
        val expected = MarkdownInline.Image("/-/imgs/issues/123/image.png?x=1&y=2", "测试图片")
        assertEquals(expected, markdownHtmlInlines((document.firstChild as HtmlBlock).literal)
            .filterIsInstance<MarkdownInline.Image>().single())
        val paragraph = MarkdownDocument.parse("**前文** $html 后文").firstChild
        val inlines = markdownInlines(paragraph)
        assertEquals(expected, inlines.filterIsInstance<MarkdownInline.Image>().single())
        assertTrue((inlines.first() as MarkdownInline.Text).style.bold)
        assertEquals(" 后文", (inlines.last() as MarkdownInline.Text).value)
    }

    @Test
    fun cnbFileHtmlLinksRenderWithTheirLabelAndDoNotLeakToFollowingText() {
        val source = """前文 <a href="/-/files/issues/123/log.txt" download>日志.txt</a> 后文"""
        val parts = markdownInlines(MarkdownDocument.parse(source).firstChild)
        assertEquals("/-/files/issues/123/log.txt", parts.filterIsInstance<MarkdownInline.Text>().single { it.value == "日志.txt" }.style.link)
        assertNull((parts.last() as MarkdownInline.Text).style.link)
        assertEquals(" 后文", (parts.last() as MarkdownInline.Text).value)
        assertTrue(markdownHtmlInlines("<script>alert(1)</script><img src='https://example.com/a.png'>")
            .none { it is MarkdownInline.Image })
    }

    private fun descendants(node: Node): List<Node> = node.children().flatMap { listOf(it) + descendants(it) }
}
