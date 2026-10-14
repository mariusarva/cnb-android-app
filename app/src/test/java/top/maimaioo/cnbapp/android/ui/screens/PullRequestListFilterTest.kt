package top.maimaioo.cnbapp.android.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test
import top.maimaioo.cnbapp.android.data.model.PullRequest
import top.maimaioo.cnbapp.android.ui.viewmodel.PullRequestListItem
import top.maimaioo.cnbapp.android.ui.viewmodel.PullRequestScope

class PullRequestListFilterTest {
    @Test
    fun noCategoryFiltersShowsOnlyCreatedOrAssignedPullRequests() {
        val createdOpen = item("1", "open", PullRequestScope.CREATED)
        val assignedOpen = item("2", "open", PullRequestScope.ASSIGNED)
        val createdAndAssignedClosed = item(
            "3",
            "closed",
            PullRequestScope.CREATED,
            PullRequestScope.ASSIGNED,
        )
        val unrelated = item("4", "open")

        val result = filterPullRequestList(
            pullRequests = listOf(createdAndAssignedClosed, unrelated, assignedOpen, createdOpen),
            includeAssigned = false,
            includeCreated = false,
            includeOpen = false,
            includeClosed = false,
        )

        assertEquals(listOf(assignedOpen, createdOpen, createdAndAssignedClosed), result)
    }

    @Test
    fun categoryAndStateFiltersCanBeCombinedAndCategoriesAreUnioned() {
        val createdOpen = item("1", "open", PullRequestScope.CREATED)
        val assignedOpen = item("2", "open", PullRequestScope.ASSIGNED)
        val sharedOpen = item("3", "open", PullRequestScope.CREATED, PullRequestScope.ASSIGNED)
        val createdClosed = item("4", "closed", PullRequestScope.CREATED)

        val result = filterPullRequestList(
            pullRequests = listOf(createdOpen, assignedOpen, sharedOpen, createdClosed),
            includeAssigned = true,
            includeCreated = true,
            includeOpen = true,
            includeClosed = false,
        )

        assertEquals(listOf(createdOpen, assignedOpen, sharedOpen), result)
    }

    private fun item(number: String, state: String, vararg scopes: PullRequestScope) =
        PullRequestListItem(
            repoPath = "group/repo",
            pullRequest = PullRequest(number = number, state = state),
            matchingScopes = scopes.toSet(),
        )
}
