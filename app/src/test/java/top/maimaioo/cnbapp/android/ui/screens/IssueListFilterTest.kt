package top.maimaioo.cnbapp.android.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test
import top.maimaioo.cnbapp.android.data.model.Issue
import top.maimaioo.cnbapp.android.data.model.RepoInfo

class IssueListFilterTest {
    @Test
    fun noSelectedFiltersShowsBothCategoriesAndStatesWithOpenFirst() {
        val openOlder = issue(number = "1", state = "open", createdAt = "2026-01-01T00:00:00Z")
        val shared = issue(number = "2", state = "open", createdAt = "2026-03-01T00:00:00Z")
        val openNewer = issue(number = "3", state = "open", createdAt = "2026-02-01T00:00:00Z")
        val closedOlder = issue(number = "4", state = "closed", createdAt = "2026-04-01T00:00:00Z")
        val closedNewer = issue(number = "5", state = "closed", createdAt = "2026-05-01T00:00:00Z")

        val issues = filterIssueLists(
            assignedOpen = listOf(openOlder, shared),
            assignedClosed = listOf(closedOlder),
            createdOpen = listOf(shared.copy(title = "Duplicate"), openNewer),
            createdClosed = listOf(closedNewer),
            includeAssigned = false,
            includeCreated = false,
            includeOpen = false,
            includeClosed = false,
        )

        assertEquals(listOf(shared, openNewer, openOlder, closedNewer, closedOlder), issues)
    }

    @Test
    fun createdAndOpenFiltersCanBeCombined() {
        val assignedOpen = issue(number = "1", state = "open")
        val createdOpen = issue(number = "2", state = "open")
        val createdClosed = issue(number = "3", state = "closed")

        val issues = filterIssueLists(
            assignedOpen = listOf(assignedOpen),
            assignedClosed = emptyList(),
            createdOpen = listOf(createdOpen),
            createdClosed = listOf(createdClosed),
            includeAssigned = false,
            includeCreated = true,
            includeOpen = true,
            includeClosed = false,
        )

        assertEquals(listOf(createdOpen), issues)
    }

    @Test
    fun createdAndClosedFiltersCanBeCombined() {
        val createdOpen = issue(number = "1", state = "open")
        val createdClosed = issue(number = "2", state = "closed")

        val issues = filterIssueLists(
            assignedOpen = emptyList(),
            assignedClosed = emptyList(),
            createdOpen = listOf(createdOpen),
            createdClosed = listOf(createdClosed),
            includeAssigned = false,
            includeCreated = true,
            includeOpen = false,
            includeClosed = true,
        )

        assertEquals(listOf(createdClosed), issues)
    }

    private fun issue(
        number: String,
        state: String,
        createdAt: String = "2026-01-01T00:00:00Z",
    ) = Issue(
        number = number,
        title = "Issue $number",
        state = state,
        repo = RepoInfo(path = "group/repo"),
        created_at = createdAt,
    )
}
