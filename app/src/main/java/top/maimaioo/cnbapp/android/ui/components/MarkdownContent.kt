package top.maimaioo.cnbapp.android.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import org.commonmark.ext.gfm.tables.*
import org.commonmark.ext.task.list.items.TaskListItemMarker
import org.commonmark.node.*
import org.commonmark.node.Paragraph as MarkdownParagraphNode
import top.maimaioo.cnbapp.android.ui.markdown.*
import top.maimaioo.cnbapp.android.utils.resolveContentLink
import top.maimaioo.cnbapp.android.utils.resolveContentImageLink
import top.yukonga.miuix.kmp.basic.HorizontalDivider

/** Issue/PR 正文、评论与 Release 更新说明的统一原生 Markdown 展示。 */
@Composable
fun MarkdownContent(source: String, modifier: Modifier = Modifier, repoPath: String? = null) {
    val document = remember(source) { MarkdownDocument.parse(source) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        document.children().forEach { MarkdownBlock(it, repoPath) }
    }
}

@Composable
private fun MarkdownBlock(node: Node, repoPath: String?) {
    when (node) {
        is Heading -> MarkdownParagraph(node, repoPath, when (node.level) {
            1 -> MaterialTheme.typography.headlineMedium
            2 -> MaterialTheme.typography.headlineSmall
            3 -> MaterialTheme.typography.titleLarge
            else -> MaterialTheme.typography.titleMedium
        })
        is MarkdownParagraphNode -> MarkdownParagraph(node, repoPath)
        is FencedCodeBlock -> CodeBlock(node.literal, node.info)
        is IndentedCodeBlock -> CodeBlock(node.literal)
        is BlockQuote -> Row {
            Text("│", color = MaterialTheme.colorScheme.primary)
            Column(Modifier.padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                node.children().forEach { MarkdownBlock(it, repoPath) }
            }
        }
        is BulletList, is OrderedList -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            node.children().forEachIndexed { index, item ->
                val task = item.children().filterIsInstance<TaskListItemMarker>().firstOrNull()
                    ?: item.firstChild?.children()?.filterIsInstance<TaskListItemMarker>()?.firstOrNull()
                Row {
                    Text(when {
                        task != null -> if (task.isChecked) "☑ " else "☐ "
                        node is OrderedList -> "${node.startNumber + index}. "
                        else -> "• "
                    }, modifier = Modifier.widthIn(min = 24.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        item.children().forEach { MarkdownBlock(it, repoPath) }
                    }
                }
            }
        }
        is ThematicBreak -> HorizontalDivider()
        is TableBlock -> MarkdownTable(node, repoPath)
        is HtmlBlock -> MarkdownInlineContent(markdownHtmlInlines(node.literal), repoPath)
        is TaskListItemMarker -> Unit
        else -> node.children().forEach { MarkdownBlock(it, repoPath) }
    }
}

@Composable
private fun CodeBlock(code: String, language: String = "") {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp)) {
        if (language.isNotBlank()) Text(language, style = MaterialTheme.typography.labelSmall)
        SelectionContainer {
            Text(code.trimEnd('\n'), fontFamily = FontFamily.Monospace,
                modifier = Modifier.horizontalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun MarkdownTable(node: TableBlock, repoPath: String?) {
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        node.children().forEach { section -> section.children().forEach { row ->
            Row {
                row.children().forEach { cell ->
                    Surface(Modifier.width(180.dp), color = if (section is TableHead)
                        MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface) {
                        Box(Modifier.padding(8.dp)) { MarkdownParagraph(cell, repoPath) }
                    }
                }
            }
            HorizontalDivider()
        } }
    }
}

@Composable
private fun MarkdownParagraph(node: Node, repoPath: String?, style: TextStyle = MaterialTheme.typography.bodyMedium) {
    val inlines = remember(node) { markdownInlines(node) }
    MarkdownInlineContent(inlines, repoPath, style)
}

@Composable
private fun MarkdownInlineContent(inlines: List<MarkdownInline>, repoPath: String?, style: TextStyle = MaterialTheme.typography.bodyMedium) {
    val context = LocalContext.current
    val linkColor = MaterialTheme.colorScheme.primary
    val codeColor = MaterialTheme.colorScheme.surfaceVariant
    // 将相邻文字合并成一个可选择的段落，图片独立布局并保持源顺序。
    val groups = remember(inlines) { buildList<List<MarkdownInline>> {
        val text = mutableListOf<MarkdownInline>()
        inlines.forEach {
            if (it is MarkdownInline.Image) {
                if (text.isNotEmpty()) { add(text.toList()); text.clear() }
                add(listOf(it))
            } else text += it
        }
        if (text.isNotEmpty()) add(text.toList())
    } }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        groups.forEach { group ->
            val image = group.singleOrNull() as? MarkdownInline.Image
            if (image != null) {
                val url = resolveContentImageLink(image.destination, repoPath)
                if (url?.startsWith("https://") == true) ContentImage(url, image.alt)
                else Text(image.alt.ifBlank { "图片链接不可用" })
            } else {
                val text = buildAnnotatedString {
                    group.filterIsInstance<MarkdownInline.Text>().forEach { part ->
                        val link = part.style.link?.let { resolveContentLink(it, repoPath) }
                        if (link != null) pushStringAnnotation("url", link)
                        withStyle(SpanStyle(
                            fontWeight = if (part.style.bold) FontWeight.Bold else null,
                            fontStyle = if (part.style.italic) FontStyle.Italic else null,
                            fontFamily = if (part.style.code) FontFamily.Monospace else null,
                            background = if (part.style.code) codeColor else androidx.compose.ui.graphics.Color.Unspecified,
                            color = if (link != null) linkColor else androidx.compose.ui.graphics.Color.Unspecified,
                            textDecoration = when {
                                part.style.strike && link != null -> TextDecoration.combine(listOf(TextDecoration.LineThrough, TextDecoration.Underline))
                                part.style.strike -> TextDecoration.LineThrough
                                link != null -> TextDecoration.Underline
                                else -> null
                            },
                        )) { append(part.value) }
                        if (link != null) pop()
                    }
                }
                SelectionContainer {
                    ClickableText(text, style = style.copy(color = MaterialTheme.colorScheme.onSurface), onClick = { offset ->
                        text.getStringAnnotations("url", offset, offset).firstOrNull()?.let {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it.item))) }
                        }
                    })
                }
            }
        }
    }
}
