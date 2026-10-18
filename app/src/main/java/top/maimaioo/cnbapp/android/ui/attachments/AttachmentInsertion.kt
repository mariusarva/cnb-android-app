package top.maimaioo.cnbapp.android.ui.attachments

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/** 仅在组词结束后插入引用，保留光标两侧文字并把附件独立成段。 */
internal fun insertCommentAttachment(value: TextFieldValue, markdown: String): TextFieldValue {
    require(value.composition == null) { "请等待输入法组词完成" }
    val before = value.text.substring(0, value.selection.min)
    val after = value.text.substring(value.selection.max)
    val insertion = (if (before.isNotEmpty() && !before.endsWith('\n')) "\n" else "") + markdown + "\n"
    return TextFieldValue(before + insertion + after, selection = TextRange(before.length + insertion.length))
}
