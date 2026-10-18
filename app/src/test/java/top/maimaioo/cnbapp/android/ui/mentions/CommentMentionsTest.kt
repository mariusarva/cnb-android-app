package top.maimaioo.cnbapp.android.ui.mentions

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import top.maimaioo.cnbapp.android.data.model.NpcRepositoryEntry
import top.maimaioo.cnbapp.android.data.model.NpcRole

class CommentMentionsTest {

    @Test
    fun repositoryModelMentionUsesCnbNpcSyntax() {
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
    fun npcNamespaceExcludesUsersAndOtherRepositoryGroups() {
        val candidates = commentMentionCandidates(emptyList()) + listOf(
            CommentMentionCandidate(handle = "npc-user", displayName = "NPC 爱好者", isUser = true),
            CommentMentionCandidate(handle = "another-user", displayName = "npc/爱好者", isUser = true),
            CommentMentionCandidate(handle = "team/assistant", roles = listOf(NpcRole("npc helper"))),
        )

        assertEquals(
            listOf("npc/CodeBuddy", "npc/hok"),
            filterCommentMentionCandidates(candidates, "NPC").map { it.handle },
        )
        assertEquals(
            listOf("npc/CodeBuddy", "npc/hok"),
            filterCommentMentionCandidates(candidates, "npc/").map { it.handle },
        )
    }

    @Test
    fun npcRepositoryAndRoleNamesCanBeSearchedWithoutNamespace() {
        val candidates = listOf(
            CommentMentionCandidate(handle = "npc/HoK", roles = listOf(NpcRole("李白"), NpcRole("鲁班"))),
            CommentMentionCandidate(handle = "npc/other", roles = listOf(NpcRole("其他"))),
        )

        assertEquals(listOf("npc/HoK"), filterCommentMentionCandidates(candidates, "hok").map { it.handle })
        assertEquals(listOf("npc/HoK"), filterCommentMentionCandidates(candidates, "李白").map { it.handle })
    }

    @Test
    fun typedRolePrefixFiltersWithinSelectedRepository() {
        val candidate = CommentMentionCandidate(
            handle = "npc/CodeBuddy",
            roles = listOf(NpcRole("glm-5.3"), NpcRole("glm-4.6"), NpcRole("deepseek-v3")),
        )
        val text = "请协助 @npc/CodeBuddy(GLM-5"
        val query = commentMentionQuery(TextFieldValue(text, TextRange(text.length)))

        assertEquals("npc/CodeBuddy(GLM-5", query?.handle)
        assertEquals(listOf("glm-5.3"), filterCommentMentionRoles(candidate, query!!.handle).map { it.name })
        assertEquals(listOf(candidate), filterCommentMentionCandidates(listOf(candidate), query.handle))
        assertEquals(candidate.roles, filterCommentMentionRoles(candidate, "npc/CodeBuddy("))
        assertEquals(listOf("deepseek-v3"), filterCommentMentionRoles(candidate, "deepseek").map { it.name })
    }

    @Test
    fun changingMentionLevelPreservesBodyAndRestoresOriginalSearch() {
        val text = "正文 @hok\n下一段"
        val value = TextFieldValue(text, TextRange("正文 @hok".length))
        val roleQuery = replaceCommentMentionQuery(value, "npc/hok(")

        assertEquals("正文 @npc/hok(\n下一段", roleQuery.text)
        assertEquals("正文 @npc/hok(".length, roleQuery.selection.end)
        assertEquals(value, replaceCommentMentionQuery(roleQuery, "hok"))
        assertEquals("正文 @npc/hok(李白)\n下一段", insertCommentMention(roleQuery, "npc/hok(李白)").text)
    }

    @Test
    fun roleSearchDoesNotRewriteComposingTextOrReopenCompletedMention() {
        val text = "@npc/hok(李白"
        val composing = TextFieldValue(text, TextRange(text.length), TextRange(9, text.length))

        assertNull(commentMentionQuery(composing))
        assertEquals(composing, replaceCommentMentionQuery(composing, "npc/other("))
        assertNull(commentMentionQuery(TextFieldValue("@npc/hok(李白)", TextRange(12))))
    }

    @Test
    fun systemCodeBuddyReusesTheAvatarWithoutBecomingARepositoryModelMention() {
        val candidates = commentMentionCandidates(
            listOf(
                NpcRepositoryEntry(
                    path = "npc/CodeBuddy",
                    roles = listOf(
                        NpcRole("first", avatarUrl = "https://example.com/first.png"),
                        NpcRole("preferred", avatarUrl = "https://example.com/preferred.png"),
                    ),
                    defaultRole = "preferred",
                    avatarUrl = "https://example.com/repository.png",
                    avatarUsername = "repository-owner",
                ),
            ),
        )
        val system = candidates.single { it.handle == "CodeBuddy" }

        assertEquals("https://example.com/preferred.png", system.avatarUrl)
        assertNull(system.avatarUsername)
        assertEquals("CodeBuddy", system.targetHandle)
        assertEquals(emptyList<NpcRole>(), system.roles)
        assertNull(system.defaultRole)
        val text = "请处理 @codebuddy\n保留正文"
        assertEquals("请处理 @CodeBuddy\n保留正文", insertCommentMention(
            TextFieldValue(text, TextRange("请处理 @codebuddy".length)), system.targetHandle).text)
        val repository = candidates.single { it.handle == "npc/CodeBuddy" }
        assertEquals(listOf("first", "preferred"), repository.roles.map { it.name })
        assertEquals("npc/CodeBuddy", repository.targetHandle)
        assertEquals(listOf(repository), filterCommentMentionCandidates(candidates, "preferred"))
        assertEquals("CodeBuddy", commentMentionCandidates(emptyList()).single { it.handle == "CodeBuddy" }.targetHandle)
    }

    @Test
    fun systemCodeBuddyAvatarFallsBackFromRoleToRepository() {
        fun system(entry: NpcRepositoryEntry) = commentMentionCandidates(listOf(entry))
            .single { it.handle == "CodeBuddy" }
        val entry = NpcRepositoryEntry(
            path = "npc/CodeBuddy",
            roles = listOf(NpcRole("no-avatar"), NpcRole("with-avatar", avatarUrl = "https://example.com/role.png")),
            defaultRole = "no-avatar",
            avatarUrl = "https://example.com/repository.png",
        )

        assertEquals("https://example.com/role.png", system(entry).avatarUrl)
        assertEquals("https://example.com/repository.png", system(entry.copy(roles = emptyList())).avatarUrl)
    }

}
