package top.maimaioo.cnbapp.android.data.model

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import top.maimaioo.cnbapp.android.network.ChangedFile
import top.maimaioo.cnbapp.android.ui.format.formatLineChanges

class PullRequestStatisticsTest {
    @Test
    fun missingResponsesAreUnknownButSuccessfulEmptyResponsesAreZero() {
        val unknown = PullRequestStatistics()
        assertNull(unknown.additions)
        assertNull(unknown.deletions)
        assertNull(unknown.changedFiles)
        assertNull(unknown.commits)
        val empty = unknown.withFiles(emptyList()).withCommits(emptyList())
        assertEquals(PullRequestStatistics(0L, 0L, 0, 0), empty)
        assertEquals("+0 / -0", formatLineChanges(empty.additions, empty.deletions))
    }

    @Test
    fun totalsUseFullFileAndCommitResponsesAndDoNotOverflowInt() {
        val totals = PullRequestStatistics().withFiles(listOf(
            ChangedFile(filename = "first.kt", additions = Int.MAX_VALUE, deletions = 2),
            ChangedFile(filename = "second.kt", additions = 10, deletions = 3),
        )).withCommits(listOf(Commit(id = "first"), Commit(id = "second")))
        assertEquals(Int.MAX_VALUE.toLong() + 10, totals.additions)
        assertEquals(5L, totals.deletions)
        assertEquals(2, totals.changedFiles)
        assertEquals(2, totals.commits)
    }

    @Test
    fun fileMissingLineCountsMustNotProduceFalseZeroOrPartialTotal() {
        val json = Json { ignoreUnknownKeys = true }
        val files = json.decodeFromString<List<ChangedFile>>("""
            [{"filename":"a.kt","additions":5,"deletions":0},
             {"filename":"image.png","patch":null}]
        """)
        assertNull(files[1].additions)
        assertNull(files[1].deletions)
        val totals = PullRequestStatistics().withFiles(files)
        assertEquals(2, totals.changedFiles)
        assertNull(totals.additions)
        assertNull(totals.deletions)
        assertEquals("行改动未提供", formatLineChanges(totals.additions, totals.deletions))
    }
}
