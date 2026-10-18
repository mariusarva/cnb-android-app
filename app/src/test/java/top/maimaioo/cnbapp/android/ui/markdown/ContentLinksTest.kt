package top.maimaioo.cnbapp.android.ui.markdown

import org.junit.Assert.*
import org.junit.Test
import top.maimaioo.cnbapp.android.utils.*

class ContentLinksTest {
    @Test
    fun cnbEditorImageAndFilePathsUseTheSameRestrictedAuthenticationScope() {
        assertTrue(isAuthenticatedContentUrl("https://cnb.cool/-/imgs/issues/123/a.png"))
        assertTrue(isAuthenticatedContentUrl("https://cnb.cool/-/files/issues/123/log.txt"))
        assertFalse(isAuthenticatedContentUrl("https://storage.example/-/imgs/issues/123/a.png"))
        assertFalse(isAuthenticatedContentUrl("https://cnb.cool/unrelated/image.png"))
    }
    @Test
    fun resolvesCnbAttachmentsAndEncodesFileNames() {
        assertEquals("https://cnb.cool/org/repo/-/assets/test%20image.png",
            resolveContentLink("/org/repo/-/assets/test image.png"))
        assertEquals("https://cnb.cool/org/repo/docs/readme.md", resolveContentLink("docs/readme.md", "org/repo"))
        assertEquals("https://example.com/a.png", resolveContentLink("//example.com/a.png"))
    }

    @Test
    fun rejectsScriptIntentLocalFilesAndEmbeddedCredentials() {
        listOf("javascript:alert(1)", "intent://a", "file:///tmp/a", "content://x/a", "https://user:pass@example.com/a")
            .forEach { assertNull(it, resolveContentLink(it)) }
    }

    @Test
    fun onlyCnbApiAndWebAssetsCanReceiveTheAccountToken() {
        assertTrue(isAuthenticatedContentUrl("https://api.cnb.cool/org/repo/-/git/contents/a.png"))
        assertTrue(isAuthenticatedContentUrl("https://cnb.cool/org/repo/-/assets/a.png"))
        listOf("https://asset.cnb.cool/a.png", "https://cnb.cool.evil.test/org/-/assets/a", "http://cnb.cool/org/-/assets/a",
            "https://cnb.cool/", "https://cnb.cool:444/org/-/assets/a", "https://user@cnb.cool/org/-/assets/a")
            .forEach { assertFalse(it, isAuthenticatedContentUrl(it)) }
    }
}
