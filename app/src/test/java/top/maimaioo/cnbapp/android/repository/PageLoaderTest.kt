package top.maimaioo.cnbapp.android.repository

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class PageLoaderTest {

    @Test
    fun mergesVisibleAndProfileReposByIdOrPath() {
        val visible = listOf(
            top.maimaioo.cnbapp.android.data.model.Repo(id = 1, path = "org/private"),
            top.maimaioo.cnbapp.android.data.model.Repo(id = 2, path = "org/shared"),
        )
        val profile = listOf(
            top.maimaioo.cnbapp.android.data.model.Repo(id = 2, path = "org/shared"),
            top.maimaioo.cnbapp.android.data.model.Repo(id = 3, path = "org/public"),
        )

        assertEquals(
            listOf("org/private", "org/shared", "org/public"),
            mergeRepos(visible, profile).map { it.path },
        )
    }

    @Test
    fun keepsLoadingAfterAShortPageUntilTheServerReturnsAnEmptyPage() = runBlocking {
        val requests = mutableListOf<Pair<Int, Int>>()

        val result = loadAllPages { page, pageSize ->
            requests += page to pageSize
            when (page) {
                1 -> (1..20).toList()
                2 -> listOf(21, 22)
                3 -> listOf(23, 24)
                else -> emptyList()
            }
        }

        assertEquals((1..24).toList(), result)
        assertEquals(listOf(1 to 20, 2 to 20, 3 to 20, 4 to 20), requests)
    }

    @Test
    fun stopsWhenServerRepeatsTheSameFullPage() = runBlocking {
        val page = (1..20).toList()
        var requestCount = 0

        val result = loadAllPages { _, _ ->
            requestCount += 1
            page
        }

        assertEquals(page, result)
        assertEquals(2, requestCount)
    }
}
