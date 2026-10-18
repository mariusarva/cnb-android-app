package top.maimaioo.cnbapp.android.ui.markdown

import org.junit.Assert.*
import org.junit.Test
import top.maimaioo.cnbapp.android.utils.*

class ContentLinksTest {
    @Test
    fun editorPathsAreRelativeToTheirRepositoryAndImageRequestsUseTheBinaryApi() {
        assertEquals("https://cnb.cool/org/group/repo/-/imgs/issues/123/a.png",
            resolveContentLink("/-/imgs/issues/123/a.png", "org/group/repo"))
        assertEquals("https://cnb.cool/org/repo/-/files/issues/123/log.txt",
            resolveContentLink("/-/files/issues/123/log.txt", "org/repo"))
        listOf("/-/imgs/issues/123/a%20b.png?download=1", "/org/repo/-/imgs/issues/123/a%20b.png?download=1",
            "https://cnb.cool/org/repo/-/imgs/issues/123/a%20b.png?download=1",
            "https://cnb.cool/-/imgs/issues/123/a%20b.png?download=1").forEach { source ->
            assertEquals(source, "https://api.cnb.cool/org/repo/-/imgs/issues/123/a%20b.png?download=1",
                resolveContentImageLink(source, "org/repo"))
        }
        assertEquals("https://api.cnb.cool/org/repo/-/imgs/pulls/456/a.svg",
            resolveContentImageLink("/-/imgs/pulls/456/a.svg", "org/repo"))
    }

    @Test
    fun imageResolutionPreservesExternalUrlsAndNeverGuessesAMissingRepository() {
        listOf("https://storage.example/-/imgs/issues/a.png?signature=fixture", "https://cnb.cool:444/org/repo/-/imgs/a.png",
            "https://cnb.cool.evil.test/org/repo/-/imgs/a.png", "https://api.cnb.cool/org/repo/-/imgs/a.png",
            "https://cnb.cool/org/repo/-/assets/a.png").forEach { source ->
            assertEquals(source, resolveContentImageLink(source, "org/repo"))
        }
        assertEquals("https://cnb.cool/-/imgs/issues/a.png", resolveContentImageLink("/-/imgs/issues/a.png"))
        assertNull(resolveContentImageLink("javascript:alert(1)", "org/repo"))
        assertNull(resolveContentImageLink("https://user:pass@cnb.cool/org/repo/-/imgs/a.png", "org/repo"))
    }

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
