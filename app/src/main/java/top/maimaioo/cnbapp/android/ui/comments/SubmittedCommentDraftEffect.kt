package top.maimaioo.cnbapp.android.ui.comments

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.TextFieldValue

/** 由 ViewModel 保留已确认的发送结果，避免成功回调只清空已销毁页面的草稿。 */
data class SubmittedComment(val repoPath: String, val number: Int, val body: String, val workMode: Boolean, val id: Long)

/** 确认编号随草稿保存，页面重建后补清本次草稿，且不会清空后续相同文本的草稿。 */
@Composable
fun SubmittedCommentDraftEffect(
    repoPath: String,
    number: Int,
    submission: SubmittedComment?,
    value: TextFieldValue,
    workMode: Boolean,
    onClear: () -> Unit,
) {
    var handledId by rememberSaveable(repoPath, number) { mutableLongStateOf(0L) }
    val currentValue by rememberUpdatedState(value)
    val currentWorkMode by rememberUpdatedState(workMode)
    val clear by rememberUpdatedState(onClear)
    LaunchedEffect(submission, repoPath, number) {
        if (submission != null && submission.repoPath == repoPath && submission.number == number && submission.id > handledId) {
            if (currentValue.text == submission.body && currentWorkMode == submission.workMode) clear()
            handledId = submission.id
        }
    }
}
