package top.maimaioo.cnbapp.android.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildRepositoryVisibilityTest {

    @Test
    fun recognizesSecretRepositoryNameIgnoringCaseAndSeparators() {
        listOf(
            "wuyin.keji/MM/api-token-key",
            "wuyin.keji/Project/API_TOKEN_KEY",
            "wuyin.keji/WuYinKeji/api token key",
            "wuyin.keji/api.token.key",
            "wuyin.keji\\MM\\api-token-key/",
        ).forEach { path ->
            assertTrue(path, isSecretRepositoryPath(path))
        }
    }

    @Test
    fun comparesOnlyTheRepositoryPathComponent() {
        assertTrue(isSecretRepositoryPath("api-token-key"))
        assertFalse(isSecretRepositoryPath("wuyin.keji/api-token-key/api"))
        assertFalse(isSecretRepositoryPath("wuyin.keji/api-token-key-service"))
        assertFalse(isSecretRepositoryPath("wuyin.keji/api-token-key-old"))
    }

    @Test
    fun visibleBuildRepositoryPathsKeepsOrdinaryRepositories() {
        assertEquals(
            listOf("wuyin.keji/app", "wuyin.keji/API-token-key-service", "wuyin.keji/demo"),
            visibleBuildRepositoryPaths(
                listOf(
                    "wuyin.keji/app",
                    "wuyin.keji/api-token-key",
                    "wuyin.keji/API-token-key-service",
                    "wuyin.keji/API_TOKEN_KEY",
                    "wuyin.keji/demo",
                ),
            ),
        )
    }
}
