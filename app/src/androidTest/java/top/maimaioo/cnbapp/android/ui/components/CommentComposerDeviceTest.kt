package top.maimaioo.cnbapp.android.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.input.TextFieldValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import top.maimaioo.cnbapp.android.data.model.NpcRepositoryEntry
import top.maimaioo.cnbapp.android.data.model.NpcRole
import top.maimaioo.cnbapp.android.ui.mentions.commentMentionCandidates
import top.maimaioo.cnbapp.android.ui.theme.CNBTheme

/** 在真实 Compose 输入框验证系统 NPC 与仓库角色的选中行为，不发送评论。 */
@RunWith(AndroidJUnit4::class)
class CommentComposerDeviceTest {
    @get:Rule val composeRule = createComposeRule()

    private val candidates = commentMentionCandidates(listOf(NpcRepositoryEntry(
        path = "npc/CodeBuddy", roles = listOf(NpcRole("deepseek-v4.1-flash")), defaultRole = "deepseek-v4.1-flash",
    ))).map { it.copy(avatarUrl = null, avatarUsername = null, avatarGroupPath = null) }

    @Test
    fun selectingSystemCodeBuddyInsertsTheSystemMentionEvenAfterRepositoryModelsLoad() {
        var draft by mutableStateOf(TextFieldValue())
        composeRule.setContent { CNBTheme { CommentComposer(draft, { draft = it }, {}, candidates = candidates) } }
        composeRule.onNode(hasSetTextAction()).performClick()
        composeRule.onNode(hasSetTextAction()).performTextInput("@codebuddy")
        composeRule.onNodeWithText("CodeBuddy").performClick()
        composeRule.runOnIdle { assertEquals("@CodeBuddy ", draft.text) }
    }

    @Test
    fun selectingTheRepositoryStillAllowsChoosingAModel() {
        var draft by mutableStateOf(TextFieldValue())
        composeRule.setContent { CNBTheme { CommentComposer(draft, { draft = it }, {}, candidates = candidates) } }
        composeRule.onNode(hasSetTextAction()).performClick()
        composeRule.onNode(hasSetTextAction()).performTextInput("@codebuddy")
        composeRule.onNodeWithText("npc/CodeBuddy").performClick()
        composeRule.onNodeWithText("deepseek-v4.1-flash").performClick()
        composeRule.runOnIdle { assertEquals("@npc/CodeBuddy(deepseek-v4.1-flash) ", draft.text) }
    }

    @Test
    fun workModeDoesNotChangeTheDraftAndCannotChangeDuringSubmission() {
        var draft by mutableStateOf(TextFieldValue("@CodeBuddy 请修复"))
        var workMode by mutableStateOf(false)
        var sending by mutableStateOf(false)
        composeRule.setContent { CNBTheme {
            CommentComposer(draft, { draft = it }, { sending = true },
                sending = sending, workMode = workMode, onWorkModeChange = { workMode = it })
        } }
        composeRule.onNodeWithText("NPC 替我上班").assertIsOff().performClick().assertIsOn()
        composeRule.runOnIdle { assertEquals("@CodeBuddy 请修复", draft.text) }
        composeRule.onNodeWithContentDescription("发送评论").performClick()
        composeRule.onNodeWithText("NPC 替我上班").assertIsOn().assertIsNotEnabled()
        composeRule.onNode(hasSetTextAction()).assertIsNotEnabled()
    }
}
