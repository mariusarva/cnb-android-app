package top.maimaioo.cnbapp.android.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.maimaioo.cnbapp.android.data.model.Repo

class BuildRepositoryVisibilityTest {

    @Test
    fun recognizesSecretRepositoryFromVisibilityLevel() {
        assertTrue(Repo(path = "acme/shared-config", visibilityLevel = "Secret").isSecretRepository)
        assertTrue(Repo(path = "acme/shared-config", visibilityLevel = "secret").isSecretRepository)
        assertTrue(Repo(path = "acme/shared-config", visibility = "Secret").isSecretRepository)
        assertFalse(Repo(path = "acme/api-token-key", visibilityLevel = "Private").isSecretRepository)
        assertFalse(Repo(path = "acme/shared-config", visibilityLevel = null).isSecretRepository)
    }

    @Test
    fun visibleBuildRepositoryPathsKeepsOrdinaryRepositories() {
        assertEquals(
            listOf(
                "wuyin.keji/app",
                "wuyin.keji/API-token-key-service",
                "wuyin.keji/API_TOKEN_KEY",
                "wuyin.keji/demo",
            ),
            visibleBuildRepositoryPaths(
                listOf(
                    Repo(path = "wuyin.keji/app", visibilityLevel = "Private"),
                    Repo(path = "wuyin.keji/api-token-key", visibilityLevel = "Secret"),
                    Repo(path = "wuyin.keji/API-token-key-service", visibilityLevel = "Public"),
                    Repo(path = "wuyin.keji/API_TOKEN_KEY", visibilityLevel = "Private"),
                    Repo(path = "wuyin.keji/demo", visibilityLevel = "Public"),
                ),
            ),
        )
    }
}
