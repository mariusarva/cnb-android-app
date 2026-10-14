package top.maimaioo.cnbapp.android.ui.format

import org.junit.Assert.assertEquals
import org.junit.Test
import top.maimaioo.cnbapp.android.data.model.Repo

class RepositoryListTest {
    @Test
    fun searchesFullPathsAndDescriptionsWithoutMergingSameNamedRepos() {
        val repos = listOf(Repo(name = "same", path = "org/a/same"), Repo(name = "same", path = "org/b/same", description = "Android"))
        assertEquals(2, filterRepositories(repos, " same ", RepositoryVisibility.ALL, RepositorySort.NAME).size)
        assertEquals(listOf("org/b/same"), filterRepositories(repos, "android", RepositoryVisibility.ALL, RepositorySort.NAME).map { it.path })
        assertEquals(listOf("org/a/same"), filterRepositories(repos, "org/a", RepositoryVisibility.ALL, RepositorySort.NAME).map { it.path })
    }

    @Test
    fun visibilityLevelTakesPrecedenceAndUnknownValuesRemainVisibleInAll() {
        val repos = listOf(Repo(path = "org/key", visibility = "public", visibilityLevel = "Secret"), Repo(path = "org/unknown"))
        assertEquals(listOf("org/key"), filterRepositories(repos, "", RepositoryVisibility.SECRET, RepositorySort.NAME).map { it.path })
        assertEquals(0, filterRepositories(repos, "", RepositoryVisibility.PUBLIC, RepositorySort.NAME).size)
        assertEquals(2, filterRepositories(repos, "", RepositoryVisibility.ALL, RepositorySort.NAME).size)
        assertEquals("密钥", repos.first().visibilityLabel())
    }

    @Test
    fun recentSortingUsesInstantsRatherThanOffsetStringsAndPutsUnknownDatesLast() {
        val repos = listOf(
            Repo(path = "org/older", updated_at = "2026-10-14T10:00:00+08:00"),
            Repo(path = "org/unknown", updated_at = "invalid"),
            Repo(path = "org/newer", last_activity = "2026-10-14T03:00:00Z"),
        )
        assertEquals(listOf("org/newer", "org/older", "org/unknown"), filterRepositories(repos, "", RepositoryVisibility.ALL, RepositorySort.RECENT).map { it.path })
    }
}
