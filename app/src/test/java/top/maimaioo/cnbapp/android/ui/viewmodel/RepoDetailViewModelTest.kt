package top.maimaioo.cnbapp.android.ui.viewmodel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.maimaioo.cnbapp.android.ui.screens.secretRepositoryWebUrl

class RepoDetailViewModelTest {
    @Test
    fun secretRepositoriesAreBlockedBeforeLoadingDetails() {
        assertFalse(repoDetailRequestsAllowed(isSecretRepository = true))
        assertTrue(repoDetailRequestsAllowed(isSecretRepository = false))
    }

    @Test
    fun secretRepositoryBrowserUrlUsesTheConfiguredCnbWebHost() {
        assertEquals(
            "https://cnb.cool/wuyin.keji/api-token-key",
            secretRepositoryWebUrl("/wuyin.keji/api-token-key/"),
        )
    }
}
