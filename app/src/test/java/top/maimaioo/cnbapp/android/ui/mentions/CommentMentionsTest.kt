package top.maimaioo.cnbapp.android.ui.mentions

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class CommentMentionsTest {

    @Test
    fun codeBuddyModelMentionUsesCnbNpcSyntax() {
        val inserted = insertCommentMention(
            TextFieldValue(
                text = "请处理 @CodeBuddy",
                selection = TextRange("请处理 @CodeBuddy".length),
            ),
            "npc/CodeBuddy(glm-5.3)",
        )

        assertEquals("请处理 @npc/CodeBuddy(glm-5.3) ", inserted.text)
        assertEquals(inserted.text.length, inserted.selection.end)
    }

    @Test
    fun mentionQueryDoesNotInterruptChineseComposition() {
        val composing = TextFieldValue(
            text = "@CodeBuddy",
            composition = TextRange(1, 10),
        )

        assertNull(commentMentionQuery(composing))
    }

    @Test
    fun codeBuddyCandidateListsConfiguredModels() {
        val candidate = DefaultCommentMentionCandidates.first()

        assertNotNull(candidate.models.find { it == "glm-5.3-flashx" })
        assertEquals("npc/CodeBuddy", candidate.targetHandle)
    }
}
