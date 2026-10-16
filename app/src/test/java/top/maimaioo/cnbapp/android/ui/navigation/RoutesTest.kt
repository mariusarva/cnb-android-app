package top.maimaioo.cnbapp.android.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class RoutesTest {

    @Test
    fun repoPathIsEncodedAsOneNavigationArgument() {
        assertEquals("repo/org%2Frepo?secret=false", Routes.repoDetail("org/repo"))
        assertEquals("repo/org%2Frepo?secret=true", Routes.repoDetail("org/repo", isSecretRepository = true))
        assertEquals("repo/org%2Frepo?secret=false&tab=pulls", Routes.repoDetail("org/repo", openPulls = true))
        assertEquals("repo/org%2Frepo?secret=false&tab=issues", Routes.repoDetail("org/repo", openIssues = true))
    }

    @Test
    fun issueAndPullRequestRoutesKeepRepositoryPathEncoded() {
        assertEquals("issue/org%2Frepo/12", Routes.issueDetail("org/repo", 12))
        assertEquals("pr/org%2Frepo/7", Routes.pullRequestDetail("org/repo", 7))
    }

    @Test
    fun codeBrowserRouteKeepsRepositoryPathEncoded() {
        assertEquals("code/org%2Frepo", Routes.codeBrowser("org/repo"))
    }

    @Test
    fun codeBrowserRouteSupportsOptionalEncodedRefsAndPaths() {
        assertEquals("code/{repoPath}?ref={ref}&path={path}", Routes.CODE_BROWSER)
        assertEquals("code/org%2Frepo?ref=feat%2Fa%20%2B%20b&path=docs%2Fread%20me.md",
            Routes.codeBrowser("org/repo", "feat/a + b", "docs/read me.md"))
        assertEquals("code/org%2Frepo?path=README.md", Routes.codeBrowser("org/repo", path = "README.md"))
    }

    @Test
    fun groupAndBuildRoutesEncodePathArguments() {
        assertEquals("group/org%2Fteam", Routes.groupRepos("org/team"))
        assertEquals("build/org%2Frepo/build%2F1", Routes.buildDetail("org/repo", "build/1"))
    }
}
