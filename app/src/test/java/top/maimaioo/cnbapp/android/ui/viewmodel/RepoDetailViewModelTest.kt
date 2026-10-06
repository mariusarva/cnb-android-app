package top.maimaioo.cnbapp.android.ui.viewmodel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.maimaioo.cnbapp.android.ui.screens.secretRepositoryWebUrl

class RepoDetailViewModelTest {
    @Test
    fun secretRepositoriesAreBlockedBeforeLoadingDetails() {
        assertFalse(isRepoDetailLoadAllowed("wuyin.keji/api-token-key"))
        assertFalse(isRepoDetailLoadAllowed("wuyin.keji/Project/api-token-key"))
        assertTrue(isRepoDetailLoadAllowed("wuyin.keji/cnb-android-app"))
    }

    @Test
    fun secretRepositoryBrowserUrlUsesTheConfiguredCnbWebHost() {
        assertEquals(
            "https://cnb.cool/wuyin.keji/api-token-key",
            secretRepositoryWebUrl("/wuyin.keji/api-token-key/"),
        )
    }
}
