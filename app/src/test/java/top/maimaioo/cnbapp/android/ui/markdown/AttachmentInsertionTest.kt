package top.maimaioo.cnbapp.android.ui.markdown

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.*
import org.junit.Test
import top.maimaioo.cnbapp.android.ui.attachments.insertCommentAttachment

class AttachmentInsertionTest {
    @Test
    fun insertsAtTheCursorWithoutLosingTextOrNpcMentions() {
        val original = TextFieldValue("@CodeBuddy 前文后文", TextRange(14))
        val inserted = insertCommentAttachment(original, "![图](https://example.com/a.png)")
        assertTrue(inserted.text.startsWith("@CodeBuddy 前文后\n![图]"))
        assertTrue(inserted.text.endsWith("\n文"))
        assertEquals(inserted.text.indexOf("\n文") + 1, inserted.selection.start)
    }

    @Test
    fun replacesTheSelectionAndSeparatesAttachmentsIntoParagraphs() {
        assertEquals("正文\n[文件](url)\n尾部", insertCommentAttachment(
            TextFieldValue("正文选中尾部", TextRange(2, 4)), "[文件](url)").text)
    }

    @Test(expected = IllegalArgumentException::class)
    fun neverOverwritesAnActiveChineseComposition() {
        insertCommentAttachment(TextFieldValue("拼音", composition = TextRange(0, 2)), "[文件](url)")
    }
}
