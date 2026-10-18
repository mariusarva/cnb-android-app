package top.maimaioo.cnbapp.android.data.model

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import top.maimaioo.cnbapp.android.ui.format.*

class RepositoryUpdateTimeTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun decodesOfficialNullableAndStringTimestamps() {
        val expected = "2026-10-18T03:00:00Z"
        for (value in listOf("\"$expected\"", """{"time":"$expected","valid":true}""", """{"Time":"$expected","Valid":true}""")) {
            assertEquals(expected, json.decodeFromString<Repo>("""{"path":"org/repo","last_updated_at":$value}""").displayUpdatedAt)
        }
    }

    @Test
    fun codeUpdatesTakePriorityOverMetadataDatesAndAffectRecentSort() {
        val nonDefaultBranchUpdate = json.decodeFromString<Repo>("""{
            "path":"org/feature-repo","updated_at":"2026-10-01T00:00:00Z",
            "last_updated_at":{"time":"2026-10-18T03:00:00Z","valid":true}
        }""")
        val defaultBranchUpdate = Repo(path = "org/main-repo", lastUpdatedAt = "2026-10-17T03:00:00Z", updated_at = "2026-10-19T00:00:00Z")
        assertEquals("2026-10-18T03:00:00Z", nonDefaultBranchUpdate.displayUpdatedAt)
        assertEquals(listOf("org/feature-repo", "org/main-repo"), filterRepositories(
            listOf(defaultBranchUpdate, nonDefaultBranchUpdate), "", RepositoryVisibility.ALL, RepositorySort.RECENT).map { it.path })
    }

    @Test
    fun mergingDirectorySourcesKeepsTheNewestCodeUpdate() {
        val primary = Repo(path = "org/repo", lastUpdatedAt = "2026-10-01T00:00:00Z")
        val secondary = Repo(path = "org/repo", lastUpdatedAt = "2026-10-18T00:00:00Z")
        assertEquals(secondary.lastUpdatedAt, top.maimaioo.cnbapp.android.repository.mergeRepos(
            listOf(primary), listOf(secondary)).single().displayUpdatedAt)
    }

    @Test
    fun invalidNullableOrMissingTimesUseValidLegacyFallbacks() {
        for (value in listOf("null", "{}", "123", """{"time":"2026-10-18T00:00:00Z","valid":false}""", "\"invalid\"")) {
            val repo = json.decodeFromString<Repo>("""{"last_updated_at":$value,"last_activity":"invalid","updated_at":"2026-10-17T00:00:00Z"}""")
            assertEquals("2026-10-17T00:00:00Z", repo.displayUpdatedAt)
        }
        assertNull(Repo().displayUpdatedAt)
    }
}
