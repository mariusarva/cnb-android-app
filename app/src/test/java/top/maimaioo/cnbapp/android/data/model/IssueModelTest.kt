package top.maimaioo.cnbapp.android.data.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class IssueModelTest {

    @Test
    fun userIssueKeepsRepositoryPathForDetailNavigation() {
        val issue = Json.decodeFromString<Issue>(
            """{"number":"53","repo":{"id":"repo-1","name":"repo","path":"org/repo"}}"""
        )

        assertEquals("org/repo", issue.repo?.path)
    }
}
