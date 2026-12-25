package top.maimaioo.cnbapp.android.auth

import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.printToLog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.Response
import top.maimaioo.cnbapp.android.AppIdentity
import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.MainActivity
import java.io.IOException
import java.io.File
import top.maimaioo.cnbapp.android.data.model.Commit
import top.maimaioo.cnbapp.android.data.model.ChannelEligibility
import top.maimaioo.cnbapp.android.data.model.InstallationRegistrationRequest
import top.maimaioo.cnbapp.android.data.model.InstallationRegistrationResponse
import top.maimaioo.cnbapp.android.data.model.PullRequest
import top.maimaioo.cnbapp.android.data.model.PullRef
import top.maimaioo.cnbapp.android.data.model.Repo
import top.maimaioo.cnbapp.android.data.model.RepoInfo
import top.maimaioo.cnbapp.android.data.model.UpdateCheckResponse
import top.maimaioo.cnbapp.android.data.model.User
import top.maimaioo.cnbapp.android.data.model.Issue
import top.maimaioo.cnbapp.android.data.model.Note
import top.maimaioo.cnbapp.android.data.model.Group
import top.maimaioo.cnbapp.android.data.model.Build
import top.maimaioo.cnbapp.android.data.model.BuildLogsResponse
import top.maimaioo.cnbapp.android.data.model.BuildStatusResponse
import top.maimaioo.cnbapp.android.data.local.HomeLayout
import top.maimaioo.cnbapp.android.data.local.HomePreferences
import top.maimaioo.cnbapp.android.network.CNBApiService
import top.maimaioo.cnbapp.android.network.CreateCommentRequest
import top.maimaioo.cnbapp.android.network.ChangedFile
import top.maimaioo.cnbapp.android.network.UpdateApiService
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import top.maimaioo.cnbapp.android.repository.AlphaEligibilityState
import top.maimaioo.cnbapp.android.repository.UpdateRepository
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModel
import top.maimaioo.cnbapp.android.ui.viewmodel.AuthViewModelFactory

/**
 * 真实 MainActivity 启动和账号守卫；仅独立 .eligibilitytest 包执行，绝不清理用户主包。
 * 通过真实 OAuth/加密存储和 UpdateRepository 配合 test-only API fixture，不连接未部署后端。
 */
@RunWith(AndroidJUnit4::class)
class AccountEligibilityStartupTest {
    @get:Rule val composeRule = createEmptyComposeRule()
    private lateinit var app: CNBApplication
    private lateinit var fixture: UpdateFixture
    private var scenario: ActivityScenario<MainActivity>? = null
    private var installationIdToRestore: String? = null
    private var originalOAuthProvider: OAuthProvider? = null
    private var authScopeJob: Job? = null
    private var generationResetScope: CoroutineScope? = null
    private var generationResetJob: Job? = null
    private val npcRequests = AtomicInteger()
    @Volatile private var crossRepoPullEnabled = false
    private var pullFiles = emptyList<ChangedFile>()
    private var paginatedPullCommits = false
    @Volatile private var pullStatisticsFail = false
    private var repositoryCodeFails = false
    private var repositoryImageFixture = false
    private val previewPng by lazy {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.BLUE)
        java.io.ByteArrayOutputStream().use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
            bitmap.recycle()
            output.toByteArray()
        }
    }
    private var repositoryPagesEnabled = false
    private var workbenchFixtureEnabled = false
    private var repositoryOverviewSecret = false
    private var repositoryOverviewForbidden = false
    private var repositoryDefaultBranch = "main"
    private var repositoryHeadFails = false
    @Volatile private var repositorySecondPageFails = false
    private val repositoryRequests = CopyOnWriteArrayList<String>()
    private var extraPullRepositories = 0
    private var paginatedOpenPulls = false
    private val pullFileRequests = AtomicInteger()
    private val pullCommitRequests = AtomicInteger()
    private val pullQueries = CopyOnWriteArrayList<PullQuery>()
    private val pullDetailPaths = CopyOnWriteArrayList<String>()
    private val commentWrites = CopyOnWriteArrayList<CommentWrite>()
    @Volatile private var commentWriteForbidden = false
    @Volatile private var commentWriteGate: CompletableDeferred<Unit>? = null

    @Before
    fun prepareIsolatedApplication() {
        val application = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as CNBApplication
        assumeTrue("只在独立测试包运行，不改用户已安装的 App 数据", application.packageName.endsWith(".eligibilitytest"))
        assumeTrue("账号资格启动验证要求 Alpha 构建", BuildConfig.CNB_UPDATE_CHANNEL == "alpha")
        app = application
        app.stopNpcPreloading()
        app.oauthManager.clearLocalSession()
        app.installationIdStore.clearAlphaInvitation()
        npcRequests.set(0)
        crossRepoPullEnabled = false
        pullFiles = emptyList()
        paginatedPullCommits = false
        pullStatisticsFail = false
        repositoryCodeFails = false
        repositoryImageFixture = false
        repositoryPagesEnabled = false
        workbenchFixtureEnabled = false
        app.homePreferences.state.value.accounts.forEach { (account, repos) ->
            repos.forEach { app.homePreferences.setPinned(account, it, false) }
        }
        app.homePreferences.setLayout(HomeLayout.CARDS)
        repositoryOverviewSecret = false
        repositoryOverviewForbidden = false
        repositoryDefaultBranch = "main"
        repositoryHeadFails = false
        repositorySecondPageFails = false
        repositoryRequests.clear()
        extraPullRepositories = 0
        paginatedOpenPulls = false
        pullFileRequests.set(0)
        pullCommitRequests.set(0)
        pullQueries.clear()
        pullDetailPaths.clear()
        commentWrites.clear()
        commentWriteForbidden = false
        commentWriteGate = null
        fixture = UpdateFixture()
        val cnb = Proxy.newProxyInstance(
            CNBApiService::class.java.classLoader,
            arrayOf(CNBApiService::class.java),
        ) { _, method, arguments ->
            when (method.name) {
                "getCurrentUser", "getUser" -> if (workbenchFixtureEnabled && app.tokenStore.accessToken?.endsWith("-b") == true) {
                    User(id = 5678L, username = "fixture-user-b", nickname = "Fixture User B")
                } else User(id = 1234L, username = "fixture-user", nickname = "Fixture User")
                "getMyGroups" -> if (workbenchFixtureEnabled && arguments?.get(0) == 1) {
                    listOf(Group(id = 1, path = "fixture", name = "Fixture Organization",
                        remark = "不展示的组织别名", description = "协作开发组织描述"))
                } else emptyList<Group>()
                "getGroupRepos" -> if (workbenchFixtureEnabled && arguments?.get(1) == 1) {
                    repositoryRequests += "group:${arguments[0]}"
                    listOf(Repo(id = 1, path = "fixture/app", name = "Repo App", visibilityLevel = "Public"))
                } else emptyList<Repo>()
                "getBuildLogs" -> {
                    if (workbenchFixtureEnabled) {
                        repositoryRequests += "home-build:${arguments?.get(0)}"
                        BuildLogsResponse(data = listOf(Build(sn = "home-build", title = "首页构建", status = "success",
                            repo_path = arguments?.get(0) as String, created_at = "2026-10-15T00:00:00Z")), total = 1)
                    } else BuildLogsResponse()
                }
                "getBuildStatus" -> BuildStatusResponse(status = "success")
                "getMyRepos", "getUserRepos" -> {
                    val pageIndex = if (method.name == "getMyRepos") 0 else 1
                    if (repositoryPagesEnabled && arguments?.get(pageIndex) == 1) {
                        repositoryRequests += method.name
                        listOf(
                            Repo(id = 1, path = "fixture/app", name = "Repo App", visibilityLevel = "Public"),
                            Repo(id = 2, path = "fixture/private", name = "Private", visibilityLevel = "Private"),
                            Repo(id = 3, path = "fixture/key", name = "Key", visibilityLevel = "Secret"),
                        )
                    } else if (crossRepoPullEnabled && arguments?.get(pageIndex) == 1) {
                        listOf(Repo(id = 1L, path = "fixture/fork", visibilityLevel = "Public",
                            forkedFromRepo = RepoInfo(path = "fixture/upstream"))) +
                            (1..extraPullRepositories).map { Repo(id = 10L + it, path = "fixture/extra-$it") }
                    } else emptyList<Repo>()
                }
                "getRepo" -> {
                    check(repositoryPagesEnabled)
                    repositoryRequests += "overview"
                    if (repositoryOverviewForbidden) throw retrofit2.HttpException(Response.error<Any>(403, "denied".toResponseBody()))
                    Repo(id = 1, path = arguments?.get(0) as String,
                        name = if (workbenchFixtureEnabled && arguments?.get(0) == "fixture/private") "Private" else "Repo App",
                        visibilityLevel = if (repositoryOverviewSecret) "Secret" else "Public",
                        description = "仓库信息示例", star_count = 12, fork_count = 3, license = "MIT")
                }
                "getHead" -> {
                    check(repositoryPagesEnabled)
                    repositoryRequests += "head"
                    if (repositoryHeadFails) throw IOException("fixture offline")
                    top.maimaioo.cnbapp.android.data.model.Branch(name = repositoryDefaultBranch, protected = true)
                }
                "getBranches" -> {
                    check(repositoryPagesEnabled)
                    val page = arguments?.get(1) as Int
                    repositoryRequests += "branches:$page"
                    if (page == 1) listOf(top.maimaioo.cnbapp.android.data.model.Branch(name = "main", protected = true)) +
                        (1..19).map { top.maimaioo.cnbapp.android.data.model.Branch(name = "branch-$it") }
                    else listOf(top.maimaioo.cnbapp.android.data.model.Branch(name = "feat/mobile + test"))
                }
                "getTags" -> {
                    check(repositoryPagesEnabled)
                    repositoryRequests += "tags"
                    listOf(top.maimaioo.cnbapp.android.data.model.Tag(name = "v-fixture"))
                }
                "getCommits" -> {
                    check(repositoryPagesEnabled)
                    val page = arguments?.get(2) as Int
                    val ref = arguments?.get(1) as String?
                    repositoryRequests += "commits:$ref:$page"
                    if (page == 2 && repositorySecondPageFails) throw IOException("fixture offline")
                    val prefix = if (ref == "main") "" else "mobile-"
                    (if (page == 1) 1..20 else 21..21).map {
                        Commit(id = "${prefix}sha-$it", title = if (prefix.isEmpty()) "提交 $it" else "mobile 提交 $it")
                    }
                }
                "getContents" -> {
                    check(repositoryPagesEnabled)
                    val ref = arguments?.get(1) as String?
                    repositoryRequests += "code:$ref"
                    if (repositoryCodeFails) throw IOException("fixture offline")
                    val marker = if (ref == "v-fixture") "from-tag.txt" else if (ref == "main") "from-main.txt" else "from-mobile.txt"
                    top.maimaioo.cnbapp.android.data.model.ContentResponse(type = "tree", entries = listOf(
                        top.maimaioo.cnbapp.android.data.model.ContentItem(name = "docs", path = "docs", type = "tree"),
                        top.maimaioo.cnbapp.android.data.model.ContentItem(name = marker, path = marker, type = "blob"),
                    ) + if (repositoryImageFixture) listOf(
                        top.maimaioo.cnbapp.android.data.model.ContentItem(name = "fixture.png", path = "fixture.png", type = "blob"),
                    ) else emptyList())
                }
                "getContentsAtPath" -> {
                    check(repositoryPagesEnabled)
                    val path = arguments?.get(1) as String
                    val ref = arguments?.get(2) as String?
                    repositoryRequests += "code:$ref:$path"
                    if (repositoryCodeFails) throw IOException("fixture offline")
                    if (repositoryImageFixture && path == "fixture.png") {
                        top.maimaioo.cnbapp.android.data.model.ContentResponse(type = "blob", size = previewPng.size.toLong())
                    } else if (path == "docs") top.maimaioo.cnbapp.android.data.model.ContentResponse(type = "tree", entries = listOf(
                        top.maimaioo.cnbapp.android.data.model.ContentItem(name = "readme.txt", path = "docs/readme.txt", type = "blob"),
                    )) else top.maimaioo.cnbapp.android.data.model.ContentResponse(type = "blob", content = "file:$ref:$path")
                }
                "getRawFileForPreview" -> {
                    check(repositoryImageFixture)
                    repositoryRequests += "raw:${arguments?.get(1)}"
                    previewPng.toResponseBody()
                }
                "getPulls" -> {
                    checkNotNull(arguments)
                    val query = PullQuery(arguments[0] as String, arguments[1] as String?,
                        arguments[2] as String?, arguments[3] as String?, arguments[4] as Int,
                        arguments[6] as String?)
                    pullQueries += query
                    if (crossRepoPullEnabled && query.repoPath == "fixture/upstream" &&
                        query.authors == "fixture-user"
                    ) when {
                        query.state == "all" && query.page == 1 -> listOf(crossRepoPull(),
                            crossRepoPull().copy(number = "3", title = "关闭 PR 回归", state = "closed"),
                            crossRepoPull().copy(number = "4", title = "合并 PR 回归", state = "merged", merged = true),
                        ) + if (paginatedOpenPulls) (1..17).map {
                                crossRepoPull().copy(number = "${100 + it}", title = "开启 PR $it")
                            } else if (query.updatedTimeBegin == null) listOf(
                                crossRepoPull().copy(number = "5", title = "旧 PR 回归", updated_at = "2020-01-01T00:00:00Z"),
                            ) else emptyList()
                        query.state == "all" && query.page == 2 && paginatedOpenPulls ->
                            listOf(crossRepoPull().copy(number = "200", title = "开启尾页 PR"))
                        else -> emptyList()
                    } else if (workbenchFixtureEnabled && query.repoPath == "fixture/app" && query.state == "open" &&
                        query.authors == null && query.assignees == null && query.page == 1) {
                        listOf(PullRequest(number = "18", title = "首页开放 PR", state = "open", repo = RepoInfo(path = "fixture/app")))
                    } else emptyList<PullRequest>()
                }
                "getMyIssues" -> if (crossRepoPullEnabled) {
                    val state = arguments?.get(0) as String
                    listOf(Issue(number = if (state == "open") "1" else "2", state = state,
                        title = if (state == "open") "开启 Issue 回归" else "关闭 Issue 回归",
                        repo = RepoInfo(path = "fixture/upstream")))
                } else emptyList<Issue>()
                "getIssues" -> {
                    checkNotNull(arguments)
                    repositoryRequests += "issues:${arguments[0]}"
                    if (workbenchFixtureEnabled && arguments[0] == "fixture/app" &&
                        arguments[1] == "open" && arguments[4] == 1) {
                        listOf(Issue(number = "7", title = "首页开放 Issue", state = "open", repo = RepoInfo(path = "fixture/app")))
                    } else emptyList<Issue>()
                }
                "getIssue" -> Issue(number = "1", title = "开启 Issue 回归", state = "open",
                    repo = RepoInfo(path = "fixture/upstream"))
                "createIssueComment", "createPullComment" -> {
                    checkNotNull(arguments)
                    val request = arguments[2] as CreateCommentRequest
                    commentWrites += CommentWrite(method.name, arguments[0] as String, arguments[1] as Int, request)
                    if (commentWriteForbidden) throw retrofit2.HttpException(Response.error<Any>(403, "denied".toResponseBody()))
                    commentWriteGate?.let { gate -> runBlocking { gate.await() } }
                    Note(id = commentWrites.size.toLong(), body = request.body, author = User(username = "fixture-user"))
                }
                "getPull" -> {
                    check(crossRepoPullEnabled)
                    checkNotNull(arguments)
                    pullDetailPaths += arguments[0] as String
                    crossRepoPull()
                }
                "getPullCommits" -> {
                    pullCommitRequests.incrementAndGet()
                    if (pullStatisticsFail) throw IOException("fixture unavailable")
                    if (paginatedPullCommits) when (arguments?.get(2)) {
                        1 -> listOf(Commit(id = "first", title = "统计第一页"))
                        2 -> listOf(Commit(id = "second", title = "统计第二页"))
                        else -> emptyList<Commit>()
                    } else emptyList<Commit>()
                }
                "getPullFiles" -> {
                    check(arguments?.get(0) == "fixture/upstream")
                    pullFileRequests.incrementAndGet()
                    if (pullStatisticsFail) throw IOException("fixture unavailable")
                    pullFiles
                }
                "getStarredNpcRepos" -> { npcRequests.incrementAndGet(); emptyList<Any>() }
                "toString" -> "CNBApiService(test fixture)"
                "hashCode" -> System.identityHashCode(this)
                "equals" -> false
                // 主界面列表、构建与 Star/fork 目录使用空页，所有 suspend 调用同步返回，不触网。
                else -> {
                    check(method.parameterTypes.lastOrNull()?.name == "kotlin.coroutines.Continuation")
                    check(arguments != null)
                    emptyList<Any>()
                }
            }
        } as CNBApiService
        replaceApplicationField("apiRepository", CNBApiRepository(cnb))
        replaceApplicationField("updateRepository", UpdateRepository(
            api = fixture,
            installationIdProvider = app.installationIdStore,
            accountSessionProvider = app.oauthManager,
        ))
    }

    @After
    fun closeApplication() {
        commentWriteGate?.complete(Unit)
        scenario?.close()
        scenario = null
        // 等待 Activity 的授权/撤销子任务退出后再恢复 provider，假 token 永不流入生产网络。
        runBlocking {
            authScopeJob?.join()
            generationResetJob?.cancelAndJoin()
        }
        authScopeJob = null
        generationResetJob = null
        generationResetScope?.cancel()
        generationResetScope = null
        if (::app.isInitialized) {
            app.stopNpcPreloading()
            installationIdToRestore?.let { previousId ->
                check(installationPreferences().edit().putString("installation_id", previousId).commit())
            }
            installationIdToRestore = null
            app.oauthManager.clearLocalSession()
            app.installationIdStore.clearAlphaInvitation()
            originalOAuthProvider?.let { replaceOAuthProvider(it) }
            originalOAuthProvider = null
        }
    }

    @Test
    fun freshStartupWithoutInvitationShowsLoginAndDoesNotLoadNpc() {
        launchActivity()
        waitForText("欢迎使用 CNB")
        composeRule.onNodeWithText("欢迎使用 CNB").assertIsDisplayed()
        composeRule.onNodeWithText("邀请码").assertDoesNotExist()
        composeRule.onNodeWithText("协作").assertDoesNotExist()
        assertEquals(0, fixture.requests.size)
        assertEquals(0, npcRequests.get())
        assertNull(app.installationIdStore.getAlphaInvitation())
        assertTrue(InstallationIdGenerator.isValid(app.installationIdStore.getOrCreate()))
    }

    @Test
    fun existingAccountGrantRestoresMainWithoutLocalInvitation() {
        fixture.grantedSessions += "account-session-a"
        authorize("a")
        launchActivity()
        waitForText("协作")
        composeRule.onNodeWithText("协作").assertIsDisplayed()
        composeRule.onNodeWithText("邀请码").assertDoesNotExist()
        assertRegistrationUsedAccountSession("a")
        assertNull(app.installationIdStore.getAlphaInvitation())
    }

    @Test
    fun cancelledEligibilityResumesWhenReturningFromPublicUpdates() {
        fixture.grantedSessions += "account-session-a"
        fixture.firstRegistrationBarrier = CompletableDeferred()
        authorize("a")
        launchActivity()
        waitForText("正在验证账号 Alpha 资格")
        composeRule.waitUntil(timeoutMillis = 5_000L) { fixture.authenticatedRegistrations.size == 1 }
        composeRule.onNodeWithText("检查 Release 更新").performClick()
        waitForText("没有可直接覆盖安装的 Release 更新")
        assertEquals(AlphaEligibilityState.NotChecked, app.updateRepository.alphaEligibility.value)
        assertTrue(fixture.requests.any { it.authorization == null })
        assertEquals(0, npcRequests.get())
        // 资格页在更新页下面时不能自动启动验证；返回后无需再点重试。
        Thread.sleep(1_200L)
        assertEquals(1, fixture.authenticatedRegistrations.size)
        composeRule.onNodeWithContentDescription("返回").performClick()
        waitForText("协作")
        assertEquals(2, fixture.authenticatedRegistrations.size)
        assertRegistrationUsedAccountSession("a")
        assertNull(app.installationIdStore.getAlphaInvitation())
    }

    @Test
    fun eligibilityResumesAfterRateLimitCooldownWithoutEarlyRequests() {
        fixture.grantedSessions += "account-session-a"
        fixture.registrationResponses += registrationError(429, retryAfter = "2")
        authorize("a")
        launchActivity()
        waitForText("资格验证请求过于频繁", substring = true)
        assertEquals(1, fixture.authenticatedRegistrations.size)
        assertEquals(0, npcRequests.get())
        waitForText("协作")
        val registrations = fixture.authenticatedRegistrations
        assertEquals(2, registrations.size)
        assertTrue("不能在 Retry-After 到期前发送资格请求",
            registrations[1].startedAtMillis - registrations[0].startedAtMillis >= 2_000L)
        assertRegistrationUsedAccountSession("a")
    }

    @Test
    fun unavailableEligibilityWaitsForExplicitRetry() {
        fixture.grantedSessions += "account-session-a"
        fixture.registrationResponses += registrationError(503)
        authorize("a")
        launchActivity()
        waitForText("暂时无法验证账号资格", substring = true)
        // 服务异常不当作待验证反复请求，也不误判成需要邀请码。
        Thread.sleep(1_200L)
        assertEquals(1, fixture.authenticatedRegistrations.size)
        composeRule.onNodeWithText("邀请码").assertDoesNotExist()
        composeRule.onNodeWithText("重新验证账号资格").assertIsEnabled().performClick()
        waitForText("协作")
        // 手动按钮还会检查 Alpha 更新，其登记是现有更新安全校验的一部分。
        composeRule.waitUntil(timeoutMillis = 5_000L) { fixture.authenticatedRegistrations.size == 3 }
    }

    private fun openRepositoryList() {
        repositoryPagesEnabled = true
        fixture.grantedSessions += "account-session-a"
        authorize("a")
        launchActivity()
        waitForText("协作")
        composeRule.onNodeWithText("仓库").performClick()
        waitForText("fixture/app")
    }

    @Test
    fun repositorySearchAndFiltersSurviveMainTabSwitchAndRefreshHitsNetwork() {
        openRepositoryList()
        composeRule.onNodeWithText("搜索名称、路径或描述").performTextInput("app")
        waitForText("显示 1 / 3 个仓库")
        composeRule.onNodeWithText("私有").performClick()
        waitForText("没有匹配的仓库，请调整搜索或筛选条件")
        composeRule.onNodeWithText("首页").performClick()
        composeRule.onNodeWithText("仓库").performClick()
        waitForText("显示 0 / 3 个仓库")
        composeRule.onNodeWithContentDescription("清空搜索").performClick()
        waitForText("fixture/private")
        val before = repositoryRequests.count { it == "getMyRepos" }
        composeRule.onNodeWithContentDescription("刷新仓库").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { repositoryRequests.count { it == "getMyRepos" } > before }
    }

    @Test
    fun repositoryTabsLoadOnDemandAndRetryTheFailedCommitPageThenOpenTagCode() {
        openRepositoryList()
        composeRule.onNodeWithText("fixture/app").performClick()
        waitForText("from-main.txt")
        assertEquals(0, repositoryRequests.count { it.startsWith("branches:") || it == "tags" || it.startsWith("commits:") })
        composeRule.onNodeWithText("提交").performClick()
        waitForText("提交 1")
        repositorySecondPageFails = true
        composeRule.onNodeWithTag("repository-page-list").performScrollToNode(hasText("加载更多"))
        composeRule.onNodeWithText("加载更多").performClick()
        waitForText("加载失败，请检查网络后重试")
        repositorySecondPageFails = false
        composeRule.onNodeWithText("重试").performClick()
        composeRule.onNodeWithTag("repository-page-list").performScrollToNode(hasText("提交 21"))
        waitForText("提交 21")
        assertEquals(listOf("commits:main:1", "commits:main:2", "commits:main:2"), repositoryRequests.filter { it.startsWith("commits:") })
        composeRule.onNodeWithText("分支").assertDoesNotExist()
        composeRule.onNodeWithText("代码").performClick()
        waitForText("from-main.txt")
        assertEquals(0, repositoryRequests.count { it.startsWith("branches:") || it == "tags" })
        composeRule.onNodeWithTag("code-ref-selector").performClick()
        waitForText("branch-1")
        composeRule.onNodeWithText("标签").performClick()
        waitForText("v-fixture")
        composeRule.onNodeWithText("v-fixture").performClick()
        waitForText("from-tag.txt")
        assertTrue(repositoryRequests.contains("code:v-fixture"))
        composeRule.onNodeWithContentDescription("返回").performClick()
        waitForText("显示 3 / 3 个仓库")
        assertEquals(1, repositoryRequests.count { it == "tags" })
    }

    @Test
    fun commitBranchFilterPaginatesRefreshesAndSurvivesVersionNavigation() {
        openRepositoryList()
        composeRule.onNodeWithText("fixture/app").performClick()
        waitForText("from-main.txt")
        composeRule.onNodeWithText("提交").performClick()
        waitForText("提交 1")
        assertEquals(listOf("commits:main:1"), repositoryRequests.filter { it.startsWith("commits:") })
        assertEquals(0, repositoryRequests.count { it.startsWith("branches:") })

        val tabBounds = composeRule.onNodeWithTag("repository-tabs").fetchSemanticsNode().boundsInRoot
        val firstTab = composeRule.onNodeWithTag("repository-tab:CODE").fetchSemanticsNode().boundsInRoot
        val lastTab = composeRule.onNodeWithTag("repository-tab:PULLS").fetchSemanticsNode().boundsInRoot
        assertEquals(tabBounds.left, firstTab.left, 1f)
        assertEquals(tabBounds.right, lastTab.right, 1f)
        assertEquals(firstTab.width, lastTab.width, 1f)
        val summary = composeRule.onNodeWithTag("commit-summary:sha-1").fetchSemanticsNode().boundsInRoot
        val action = composeRule.onNodeWithTag("commit-version:sha-1").fetchSemanticsNode().boundsInRoot
        assertTrue("版本入口应在提交摘要右侧", action.left >= summary.right)

        composeRule.onNodeWithTag("commit-ref-selector").performClick()
        waitForText("搜索分支")
        composeRule.onNodeWithText("标签").assertDoesNotExist()
        composeRule.onNodeWithTag("commit-ref-search").performTextInput("mobile")
        waitForText("feat/mobile + test")
        composeRule.onNodeWithText("feat/mobile + test").performClick()
        waitForText("mobile 提交 1")
        composeRule.onNodeWithText("提交 1").assertDoesNotExist()
        assertTrue(repositoryRequests.contains("branches:2"))
        assertTrue(repositoryRequests.contains("commits:feat/mobile + test:1"))
        saveRepositoryScreenshot("repository-commits.png")

        composeRule.onNodeWithTag("repository-page-list").performScrollToNode(hasText("加载更多"))
        composeRule.onNodeWithText("加载更多").performClick()
        composeRule.onNodeWithTag("repository-page-list").performScrollToNode(hasText("mobile 提交 21"))
        waitForText("mobile 提交 21")
        assertTrue(repositoryRequests.contains("commits:feat/mobile + test:2"))
        composeRule.onNodeWithTag("commit-version:mobile-sha-21").performClick()
        waitForText("from-mobile.txt")
        assertTrue(repositoryRequests.contains("code:mobile-sha-21"))
        composeRule.onNodeWithContentDescription("返回").performClick()
        waitForText("mobile 提交 21")
        composeRule.onNodeWithText("feat/mobile + test").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("刷新当前标签").performClick()
        composeRule.onNodeWithTag("repository-page-list").performScrollToNode(hasText("mobile 提交 1"))
        waitForText("mobile 提交 1")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            repositoryRequests.count { it == "commits:feat/mobile + test:1" } == 2
        }
        composeRule.onNodeWithTag("commit-ref-selector").performClick()
        waitForText("搜索分支")
        composeRule.onNodeWithText("main").performClick()
        waitForText("提交 1")
        composeRule.onNodeWithText("mobile 提交 1").assertDoesNotExist()
    }

    private fun saveRepositoryScreenshot(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val screenshot = instrumentation.uiAutomation.takeScreenshot()
        File(instrumentation.targetContext.getExternalFilesDir(null), name).outputStream().use {
            check(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        screenshot.recycle()
    }

    @Test
    fun workbenchPinsSortsAndPersistsLayoutThroughSettingsAndActivityRecreation() {
        workbenchFixtureEnabled = true
        openRepositoryList()
        composeRule.onNodeWithContentDescription("钉住 Repo App").performClick()
        composeRule.onNodeWithContentDescription("钉住 Private").performScrollTo().performClick()
        composeRule.onNodeWithText("首页").performClick()
        waitForText("1 个开放 PR")
        composeRule.onNodeWithText("fixture-user").assertIsDisplayed()
        composeRule.onNodeWithTag("pinned-project:fixture/app").assertIsDisplayed()
        saveRepositoryScreenshot("workbench-cards.png")
        composeRule.onNodeWithText("排序").performClick()
        val actions = composeRule.onNodeWithTag("project-drag:fixture/private").performScrollTo()
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        composeRule.runOnIdle { actions.first { it.label == "上移" }.action() }
        composeRule.onNodeWithText("完成").performClick()
        val account = HomePreferences.accountKey(User(id = 1234L))!!
        composeRule.waitUntil(5_000L) { app.homePreferences.state.value.accounts[account]?.firstOrNull()?.path == "fixture/private" }

        composeRule.onNodeWithText("我的").performClick()
        composeRule.onNodeWithText("设置").performScrollTo().performClick()
        composeRule.onNodeWithText("首页布局").performClick()
        composeRule.onNodeWithText("紧凑列表").performClick()
        composeRule.waitUntil(5_000L) { app.homePreferences.state.value.layout == HomeLayout.COMPACT }
        composeRule.onNodeWithContentDescription("返回").performClick()
        composeRule.onNodeWithText("首页常用项目").performClick()
        waitForText("已钉住 2 个项目")
        composeRule.onNodeWithContentDescription("解除钉住 Private").assertIsDisplayed()
        saveRepositoryScreenshot("workbench-project-settings.png")
        composeRule.onNodeWithContentDescription("返回").performClick()
        composeRule.onNodeWithContentDescription("返回").performClick()
        composeRule.onNodeWithText("首页").performClick()
        waitForText("1 个开放 PR")
        saveRepositoryScreenshot("workbench-compact.png")
        scenario!!.recreate()
        waitForText("常用项目")
        assertEquals(HomeLayout.COMPACT, app.homePreferences.state.value.layout)
        assertEquals(listOf("fixture/private", "fixture/app"), app.homePreferences.state.value.accounts[account]!!.map { it.path })
        composeRule.onNodeWithContentDescription("解除钉住 Private").performScrollTo().performClick()
        composeRule.onNodeWithTag("pinned-project:fixture/private").assertDoesNotExist()
        composeRule.onNodeWithText("撤销").performClick()
        composeRule.onNodeWithTag("pinned-project:fixture/private").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("pinned-project-list").performScrollToNode(hasText("1 个开放 Issue"))
        composeRule.onNodeWithText("1 个开放 Issue").performClick()
        composeRule.onNodeWithTag("repository-tab:ISSUES").assertIsSelected()
        waitForText("首页开放 Issue")
        composeRule.onNodeWithContentDescription("返回").performClick()
        composeRule.onNodeWithTag("pinned-project-list").performScrollToNode(hasText("1 个开放 PR"))
        composeRule.onNodeWithText("1 个开放 PR").performClick()
        composeRule.onNodeWithTag("repository-tab:PULLS").assertIsSelected()
        waitForText("首页开放 PR")
    }

    @Test
    fun pinNoticeDisappearsAutomaticallyAndUnpinStillSupportsUndo() {
        workbenchFixtureEnabled = true
        openRepositoryList()
        composeRule.onNodeWithContentDescription("钉住 Repo App").performClick()
        waitForText("已钉住到首页")
        composeRule.waitUntil(10_000L) {
            composeRule.onAllNodesWithText("已钉住到首页").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithText("首页").performClick()
        waitForText("1 个开放 Issue")
        composeRule.onNodeWithContentDescription("解除钉住 Repo App").performClick()
        waitForText("已解除钉住")
        composeRule.onNodeWithTag("pinned-project:fixture/app").assertDoesNotExist()
        composeRule.onNodeWithText("撤销").performClick()
        composeRule.onNodeWithTag("pinned-project:fixture/app").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("解除钉住 Repo App").performClick()
        waitForText("已解除钉住")
        composeRule.waitUntil(10_000L) {
            composeRule.onAllNodesWithText("已解除钉住").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithText("暂无钉住的仓库").assertIsDisplayed()
        composeRule.onNodeWithText("撤销").assertDoesNotExist()
    }

    @Test
    fun workbenchOrganizationsAndSecretPinsRespectAccountAndRequestBoundaries() {
        workbenchFixtureEnabled = true
        repositoryPagesEnabled = true
        app.homePreferences.setPinned("id:1234", Repo(path = "fixture/key", name = "Key", visibilityLevel = "Secret"), true)
        fixture.grantedSessions += "account-session-a"
        authorize("a")
        launchActivity()
        waitForText("密钥仓库 · 请在网页查看")
        assertFalse(repositoryRequests.any { it == "overview" || it.startsWith("home-build:") || it.startsWith("issues:") })
        composeRule.onNodeWithText("我的组织").performClick()
        waitForText("Fixture Organization")
        composeRule.onNodeWithText("协作开发组织描述").assertIsDisplayed()
        composeRule.onNodeWithText("不展示的组织别名").assertDoesNotExist()
        composeRule.onNodeWithText("Fixture Organization").performClick()
        waitForText("fixture/app")
        assertTrue(repositoryRequests.contains("group:fixture"))
        composeRule.onNodeWithContentDescription("钉住 Repo App").performClick()
        composeRule.onNodeWithContentDescription("返回").performClick()
        composeRule.onNodeWithContentDescription("返回").performClick()
        waitForText("1 个开放 PR")
        composeRule.onNodeWithText("构建通过").performClick()
        waitForText("首页构建")
        composeRule.onNodeWithContentDescription("返回").performClick()
        scenario!!.close()
        scenario = null
        app.oauthManager.clearLocalSession()
        // fixture 手动切换会话，也执行产品退出流程已有的仓库缓存清理。
        app.apiRepository.clearSessionCache()
        fixture.grantedSessions += "account-session-b"
        authorize("b")
        launchActivity()
        waitForText("暂无钉住的仓库")
        composeRule.onNodeWithTag("pinned-project:fixture/key").assertDoesNotExist()
        assertTrue(app.homePreferences.state.value.accounts["id:1234"]!!.isNotEmpty())
        assertTrue(app.homePreferences.state.value.accounts["id:5678"].isNullOrEmpty())
    }

    @Test
    fun profileScrollsWithinMainNavigationAndRetainsPositionAcrossTabsAndUpdates() {
        fixture.grantedSessions += "account-session-a"
        authorize("a")
        launchActivity()
        waitForText("协作")
        composeRule.onNodeWithText("我的").performClick()
        waitForText("Fixture User")
        composeRule.onNode(hasScrollAction()).performTouchInput { swipeUp() }
        composeRule.onNodeWithText("退出登录").assertIsDisplayed()
        saveRepositoryScreenshot("profile-scroll-bottom.png")

        composeRule.onNodeWithText("首页").performClick()
        composeRule.onNodeWithText("我的").performClick()
        composeRule.onNodeWithText("退出登录").assertIsDisplayed()
        composeRule.onNodeWithText("设置").performScrollTo().performClick()
        composeRule.onNodeWithText("应用更新").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("返回").performClick()
        composeRule.onNodeWithText("应用更新").performScrollTo().performClick()
        waitForText("当前版本", substring = true)
        composeRule.onNodeWithContentDescription("返回").performClick()
        composeRule.onNodeWithText("应用更新").assertIsDisplayed()
        composeRule.onNode(hasScrollAction()).performTouchInput { swipeDown() }
        composeRule.onNodeWithText("Fixture User").assertIsDisplayed()
        saveRepositoryScreenshot("profile-scroll-top.png")
    }

    @Test
    fun backReturnsEachMainTabToHomeBeforeLeavingAndKeepsDetailNavigation() {
        openRepositoryList()
        composeRule.onNodeWithText("fixture/app").performClick()
        waitForText("from-main.txt")
        androidx.test.espresso.Espresso.pressBack()
        waitForText("搜索名称、路径或描述")
        androidx.test.espresso.Espresso.pressBack()
        waitForText("常用项目")
        listOf("协作", "构建", "我的", "仓库").forEach { tab ->
            composeRule.onNodeWithText(tab).performClick()
            androidx.test.espresso.Espresso.pressBack()
            composeRule.onNodeWithText("常用项目").assertIsDisplayed()
            assertEquals(Lifecycle.State.RESUMED, scenario!!.state)
        }
        androidx.test.espresso.Espresso.pressBackUnconditionally()
        composeRule.waitUntil(5_000L) { scenario!!.state != Lifecycle.State.RESUMED }
    }

    @Test
    fun settingsUpdatesAndDiagnosticsReturnToTheirParentWithBothBackControls() {
        fixture.grantedSessions += "account-session-a"
        authorize("a")
        launchActivity()
        waitForText("常用项目")
        composeRule.onNodeWithText("我的").performClick()
        composeRule.onNodeWithText("应用更新").performScrollTo().performClick()
        waitForText("当前版本", substring = true)
        androidx.test.espresso.Espresso.pressBack()
        composeRule.onNodeWithText("应用更新").assertIsDisplayed()
        composeRule.onNodeWithText("设置").performScrollTo().performClick()
        composeRule.onNodeWithText("应用更新").assertDoesNotExist()
        waitForText("首页布局")
        repeat(2) { attempt ->
            composeRule.onNodeWithText("诊断日志").performScrollTo().performClick()
            waitForText("Debug / Alpha 本地记录")
            composeRule.onNodeWithText("导出完整日志").assertIsDisplayed()
            if (attempt == 0) composeRule.onNodeWithContentDescription("返回").performClick()
            else androidx.test.espresso.Espresso.pressBack()
            waitForText("首页布局")
            composeRule.onNodeWithText("诊断日志").assertIsDisplayed()
        }
        composeRule.onNodeWithContentDescription("返回").performClick()
        composeRule.onNodeWithText("设置").assertIsDisplayed()
        androidx.test.espresso.Espresso.pressBack()
        composeRule.onNodeWithText("常用项目").assertIsDisplayed()
    }

    @Test
    fun actualDefaultBranchIsVisibleInCodeAndCommitsWithoutOpeningBranchListAndHeadCanRetry() {
        openRepositoryList()
        repositoryDefaultBranch = "release/稳定 + Android"
        repositoryHeadFails = true
        composeRule.onNodeWithText("fixture/app").performClick()
        waitForText("加载失败，请检查网络后重试")
        composeRule.onNodeWithText("默认分支").assertDoesNotExist()
        assertEquals(0, repositoryRequests.count { it.startsWith("code:") })
        repositoryHeadFails = false
        composeRule.onNodeWithText("重试").performClick()
        waitForText("from-mobile.txt")
        composeRule.onNodeWithText(repositoryDefaultBranch).assertIsDisplayed()
        assertTrue(repositoryRequests.contains("code:$repositoryDefaultBranch"))
        saveRepositoryScreenshot("repository-default-code.png")
        composeRule.onNodeWithText("提交").performClick()
        waitForText("mobile 提交 1")
        composeRule.onNodeWithText(repositoryDefaultBranch).assertIsDisplayed()
        assertTrue(repositoryRequests.contains("commits:$repositoryDefaultBranch:1"))
        assertEquals(2, repositoryRequests.count { it == "head" })
        assertEquals(0, repositoryRequests.count { it.startsWith("branches:") })
        composeRule.onNodeWithText("默认分支").assertDoesNotExist()
        saveRepositoryScreenshot("repository-default-commits.png")
    }

    @Test
    fun repositoryInformationAndTabSwitchPreserveCodeBranchAndFileWhileRefreshReadsCurrentVersion() {
        openRepositoryList()
        composeRule.onNodeWithText("fixture/app").performClick()
        waitForText("from-main.txt")
        composeRule.onNodeWithTag("repository-tab:CODE").assertIsSelected()
        composeRule.onNodeWithText("概览").assertDoesNotExist()
        composeRule.onNodeWithText("浏览代码").assertDoesNotExist()
        saveRepositoryScreenshot("repository-code.png")
        composeRule.onNodeWithTag("code-ref-selector").performClick()
        waitForText("搜索分支")
        composeRule.onNodeWithTag("code-ref-search").performTextInput("mobile")
        waitForText("feat/mobile + test")
        composeRule.onNodeWithText("feat/mobile + test").performClick()
        waitForText("from-mobile.txt")
        composeRule.onNodeWithText("docs").performClick()
        waitForText("readme.txt")
        composeRule.onNodeWithText("readme.txt").performClick()
        waitForText("file:feat/mobile + test:docs/readme.txt")
        val beforeInfo = repositoryRequests.size
        composeRule.onNodeWithContentDescription("仓库信息").performClick()
        waitForText("仓库信息示例")
        composeRule.onNodeWithText("许可证：MIT").assertIsDisplayed()
        saveRepositoryScreenshot("repository-information.png")
        assertEquals("信息面板复用已加载元数据", beforeInfo, repositoryRequests.size)
        androidx.test.espresso.Espresso.pressBack()
        waitForText("file:feat/mobile + test:docs/readme.txt")
        composeRule.onNodeWithText("提交").performClick()
        waitForText("提交 1")
        composeRule.onNodeWithText("代码").performClick()
        waitForText("file:feat/mobile + test:docs/readme.txt")
        composeRule.onNodeWithTag("code-location").assertIsDisplayed()
        assertEquals(1, repositoryRequests.count { it == "code:feat/mobile + test:docs/readme.txt" })
        composeRule.onNodeWithContentDescription("刷新当前标签").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            repositoryRequests.count { it == "code:feat/mobile + test:docs/readme.txt" } == 2
        }
        waitForText("file:feat/mobile + test:docs/readme.txt")
        composeRule.onNodeWithContentDescription("仓库信息").performClick()
        waitForText("默认分支：main")
        composeRule.onNodeWithContentDescription("刷新仓库信息").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { repositoryRequests.count { it == "overview" } == 2 }
        composeRule.onNodeWithContentDescription("关闭仓库信息").performClick()
        waitForText("file:feat/mobile + test:docs/readme.txt")
        composeRule.onNodeWithContentDescription("仓库信息").performClick()
        waitForText("默认分支：main")
        composeRule.onNodeWithText("默认分支：main").performClick()
        waitForText("from-main.txt")
        composeRule.onNodeWithTag("repository-tab:CODE").assertIsSelected()
        composeRule.onNodeWithText("file:feat/mobile + test:docs/readme.txt").assertDoesNotExist()
    }

    @Test
    fun repositoryInformationPermissionFailureClearsCodeAndRetryStartsAtRoot() {
        openRepositoryList()
        composeRule.onNodeWithText("fixture/app").performClick()
        waitForText("from-main.txt")
        composeRule.onNodeWithText("docs").performClick()
        waitForText("readme.txt")
        composeRule.onNodeWithText("readme.txt").performClick()
        waitForText("file:main:docs/readme.txt")
        repositoryOverviewForbidden = true
        composeRule.onNodeWithContentDescription("仓库信息").performClick()
        waitForText("仓库信息示例")
        composeRule.onNodeWithContentDescription("刷新仓库信息").performClick()
        waitForText("无法读取，请检查登录授权与仓库访问权限")
        composeRule.onNodeWithText("file:main:docs/readme.txt").assertDoesNotExist()
        repositoryOverviewForbidden = false
        composeRule.onNodeWithText("重试").performClick()
        waitForText("from-main.txt")
        composeRule.onNodeWithText("file:main:docs/readme.txt").assertDoesNotExist()
        assertEquals(2, repositoryRequests.count { it == "code:main" })
    }

    @Test
    fun secretDiscoveredInRepositoryMetadataBlocksDefaultCodeTab() {
        openRepositoryList()
        repositoryOverviewSecret = true
        composeRule.onNodeWithText("fixture/app").performClick()
        waitForText("该仓库仅支持网页访问")
        assertEquals(1, repositoryRequests.count { it == "overview" })
        assertEquals(0, repositoryRequests.count { it.startsWith("code:") || it.startsWith("branches:") || it == "tags" || it.startsWith("commits:") })
    }

    @Test
    fun codeBranchSearchReadsLaterPagesAndSwitchingClearsTheOldDirectoryAndFile() {
        openRepositoryList()
        composeRule.onNodeWithText("fixture/app").performClick()
        waitForText("from-main.txt")
        composeRule.onNodeWithText("docs").performClick()
        waitForText("readme.txt")
        composeRule.onNodeWithText("readme.txt").performClick()
        waitForText("file:main:docs/readme.txt")
        composeRule.onNodeWithTag("code-ref-selector").performClick()
        waitForText("搜索分支")
        composeRule.onNodeWithTag("code-ref-search").performTextInput("mobile")
        waitForText("feat/mobile + test")
        composeRule.onNodeWithText("feat/mobile + test").performClick()
        waitForText("from-mobile.txt")
        composeRule.onNodeWithText("file:main:docs/readme.txt").assertDoesNotExist()
        assertTrue(repositoryRequests.contains("branches:2"))
        assertTrue(repositoryRequests.contains("code:feat/mobile + test"))
        composeRule.onNodeWithText("docs").performClick()
        waitForText("readme.txt")
        composeRule.onNodeWithText("readme.txt").performClick()
        waitForText("file:feat/mobile + test:docs/readme.txt")
        composeRule.onNodeWithContentDescription("返回").performClick()
        waitForText("readme.txt")
        composeRule.onNodeWithContentDescription("返回").performClick()
        waitForText("from-mobile.txt")
        composeRule.onNodeWithContentDescription("返回").performClick()
        waitForText("显示 3 / 3 个仓库")
    }

    @Test
    fun codeReadFailureHasRetryAndBackExitsOnlyTheFailedFile() {
        openRepositoryList()
        composeRule.onNodeWithText("fixture/app").performClick()
        waitForText("from-main.txt")
        repositoryCodeFails = true
        composeRule.onNodeWithText("from-main.txt").performClick()
        waitForText("加载失败，请检查网络后重试")
        repositoryCodeFails = false
        composeRule.onNodeWithText("重试").performClick()
        waitForText("file:main:from-main.txt")
        composeRule.onNodeWithContentDescription("返回").performClick()
        waitForText("from-main.txt")
        assertEquals(2, repositoryRequests.count { it == "code:main:from-main.txt" })
        repositoryCodeFails = true
        composeRule.onNodeWithText("from-main.txt").performClick()
        waitForText("加载失败，请检查网络后重试")
        repositoryCodeFails = false
        composeRule.onNodeWithContentDescription("返回").performClick()
        waitForText("from-main.txt")
    }

    @Test
    fun repositoryImageWithoutInlineContentReadsRawAndDisplaysDecodedPixels() {
        repositoryImageFixture = true
        openRepositoryList()
        composeRule.onNodeWithText("fixture/app").performClick()
        waitForText("fixture.png")
        composeRule.onNodeWithText("fixture.png").performClick()
        composeRule.waitUntil(5_000) { repositoryRequests.contains("raw:main/fixture.png") }
        val image = composeRule.onNodeWithContentDescription("fixture.png")
        composeRule.waitUntil(5_000) {
            runCatching {
                val pixels = image.captureToImage().toPixelMap()
                val center = pixels[pixels.width / 2, pixels.height / 2]
                center.blue > 0.9f && center.red < 0.1f && center.green < 0.1f
            }.getOrDefault(false)
        }
        image.assertIsDisplayed().performClick()
        composeRule.onNodeWithText("关闭").assertIsDisplayed().performClick()
        composeRule.onNodeWithContentDescription("返回").performClick()
        waitForText("from-main.txt")
    }

    @Test
    fun secretRepositoryShowsWebNoticeWithoutCallingAnyContentEndpoint() {
        openRepositoryList()
        composeRule.onNodeWithText("fixture/key").performClick()
        waitForText("该仓库仅支持网页访问")
        assertEquals(0, repositoryRequests.count { it == "overview" || it.startsWith("branches:") || it == "tags" || it.startsWith("commits:") })
    }

    @Test
    fun createdCrossRepoPullAppearsInCollaborationAndOpensTargetRepository() {
        openCrossRepoPull()
        composeRule.waitUntil(timeoutMillis = 5_000L) { pullQueries.size >= 4 }
        assertEquals(setOf("fixture/fork", "fixture/upstream"), pullQueries.map { it.repoPath }.toSet())
        assertTrue(pullQueries.all { it.state == "all" &&
            ((it.authors == "fixture-user" && it.assignees == null) ||
                (it.authors == null && it.assignees == "fixture-user")) })
        assertEquals(listOf("fixture/upstream"), pullDetailPaths.toList())
    }

    @Test
    fun reopeningPullReusesBackgroundStatisticsAndSelectedTabContent() {
        pullFiles = listOf(ChangedFile(filename = "cached.kt", patch = "+cached"))
        openCrossRepoPull()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            pullFileRequests.get() == 1 && pullCommitRequests.get() == 1
        }
        composeRule.onNodeWithText("提交").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) { pullCommitRequests.get() == 1 }
        composeRule.onNodeWithText("文件").performClick()
        waitForText("cached.kt")
        assertEquals(1, pullFileRequests.get())
        composeRule.onNodeWithContentDescription("返回").performClick()
        waitForText("跨仓 PR 回归")
        composeRule.onNodeWithText("跨仓 PR 回归").performClick()
        waitForText("概览")
        composeRule.waitForIdle()
        assertEquals(1, pullDetailPaths.size)
        composeRule.onNodeWithText("文件").performClick()
        waitForText("cached.kt")
        assertEquals(1, pullFileRequests.get())
        composeRule.onNodeWithContentDescription("刷新 PR 详情").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) { pullFileRequests.get() == 2 }
        waitForText("cached.kt")
    }

    @Test
    fun overviewShowsFileTotalsAndAllCommitPagesWithoutSwitchingTabs() {
        paginatedPullCommits = true
        pullFiles = listOf(
            ChangedFile(filename = "first.kt", additions = 5, deletions = 2),
            ChangedFile(filename = "second.kt", additions = 4, deletions = 1),
        )
        openCrossRepoPull()
        waitForText("+9 / -3")
        waitForText("2 提交")
        composeRule.onNodeWithText("2 文件").assertIsDisplayed()
        assertEquals(1, pullFileRequests.get())
        assertEquals(3, pullCommitRequests.get())
        composeRule.onNodeWithText("提交").performClick()
        waitForText("统计第二页")
        assertEquals(3, pullCommitRequests.get())
    }

    @Test
    fun failedStatisticsShowUnknownAndRetryRecoversWithoutFalseZeros() {
        pullStatisticsFail = true
        pullFiles = listOf(ChangedFile(filename = "fixed.kt", additions = 7, deletions = 2))
        openCrossRepoPull()
        waitForText("部分统计未能加载")
        composeRule.onNodeWithText("— 文件").assertIsDisplayed()
        composeRule.onNodeWithText("— 提交").assertIsDisplayed()
        composeRule.onNodeWithText("0 文件").assertDoesNotExist()
        composeRule.onNodeWithText("0 提交").assertDoesNotExist()
        composeRule.onNodeWithText("+0 / -0").assertDoesNotExist()
        pullStatisticsFail = false
        composeRule.onNodeWithText("重试统计").performClick()
        waitForText("+7 / -2")
        waitForText("0 提交")
        composeRule.onNodeWithText("1 文件").assertIsDisplayed()
    }

    @Test
    fun recreatedCollaborationReusesPagesAndExplicitRefreshReadsAgain() {
        openCrossRepoPull()
        composeRule.onNodeWithContentDescription("返回").performClick()
        waitForText("跨仓 PR 回归")
        composeRule.waitUntil(timeoutMillis = 8_000L) { pullQueries.size == 4 }
        composeRule.onNodeWithText("首页").performClick()
        composeRule.onNodeWithText("协作").performClick()
        composeRule.onNodeWithText("PR").performClick()
        waitForText("跨仓 PR 回归")
        composeRule.waitForIdle()
        assertEquals(4, pullQueries.size)
        composeRule.onNodeWithContentDescription("刷新 PR").performClick()
        composeRule.waitUntil(timeoutMillis = 8_000L) { pullQueries.size == 8 }
        waitForText("跨仓 PR 回归")
    }

    @Test
    fun pullDateRangeDefaultsToThreeMonthsAndAllTimeReloadsOnlyItsOwnPages() {
        openCrossRepoPull()
        composeRule.onNodeWithContentDescription("返回").performClick()
        waitForText("跨仓 PR 回归")
        composeRule.waitUntil(timeoutMillis = 8_000L) { pullQueries.size == 4 }
        composeRule.onNodeWithText("最近 3 个月").assertIsDisplayed()
        assertTrue(pullQueries.all { it.updatedTimeBegin ==
            top.maimaioo.cnbapp.android.repository.PullRequestPeriod.THREE_MONTHS.updatedTimeBegin() })
        composeRule.onNodeWithText("旧 PR 回归").assertDoesNotExist()
        composeRule.onNodeWithText("最近 3 个月").performClick()
        composeRule.onNodeWithText("全部时间").performClick()
        composeRule.waitUntil(timeoutMillis = 8_000L) { pullQueries.size == 8 }
        waitForText("旧 PR 回归")
        assertTrue(pullQueries.takeLast(4).all { it.updatedTimeBegin == null })
        composeRule.onNodeWithText("全部时间").performClick()
        composeRule.onNodeWithText("最近 3 个月").performClick()
        waitForText("跨仓 PR 回归")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("旧 PR 回归").assertDoesNotExist()
        assertEquals("返回有效范围复用分页缓存", 8, pullQueries.size)
    }

    @Test
    fun pullFileTabAcceptsRepeatedNamesAndReopensAfterScrolling() {
        // 同名记录不能直接用 filename 作 LazyColumn key，也不能去重后丢掉变更。
        pullFiles = listOf(
            ChangedFile(filename = "README.md", status = "modify", additions = 1, deletions = 0),
            ChangedFile(filename = "README.md", status = "add", additions = 2, deletions = 0),
        ) + (1..20).map { ChangedFile(filename = "src/File$it.kt", status = "modify") }
        openCrossRepoPull()
        waitForText("文件")
        composeRule.onNodeWithText("文件").performClick()
        waitForText("README.md")
        composeRule.onAllNodesWithText("README.md").assertCountEquals(2)
        composeRule.onNodeWithText("modify · +1 / -0").assertIsDisplayed()
        composeRule.onNodeWithText("add · +2 / -0").assertIsDisplayed()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText("src/File20.kt"))
        composeRule.onNodeWithText("src/File20.kt").assertIsDisplayed()
        composeRule.onNodeWithText("概览").performClick()
        composeRule.onNodeWithText("文件").performClick()
        composeRule.onAllNodesWithText("README.md").assertCountEquals(2)
    }

    @Test
    fun pullFileTabAcceptsBlankNamesAndBinaryChanges() {
        pullFiles = listOf(
            ChangedFile(status = "delete", additions = 0, deletions = 3),
            ChangedFile(status = "rename", additions = 4, deletions = 0),
            ChangedFile(filename = "assets/icon.png", status = "add"),
        )
        openCrossRepoPull()
        waitForText("文件")
        composeRule.onNodeWithText("文件").performClick()
        waitForText("assets/icon.png")
        composeRule.onNodeWithText("delete · +0 / -3").assertIsDisplayed()
        composeRule.onNodeWithText("rename · +4 / -0").assertIsDisplayed()
        composeRule.onNodeWithText("assets/icon.png").assertIsDisplayed()
        val before = pullFileRequests.get()
        composeRule.onNodeWithText("assets/icon.png").performClick()
        composeRule.onNodeWithText("接口未提供文本差异，可能是二进制文件或差异内容受限。").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("返回文件列表").performClick()
        assertEquals(before, pullFileRequests.get())
    }

    @Test
    fun tappingDuplicateFileRowsShowsTheirOwnPatchWithoutMoreRequests() {
        pullFiles = listOf(
            ChangedFile(filename = "README.md", status = "modify", additions = 1, deletions = 0,
                patch = "@@ -10 +20 @@\n-old line\n+new line"),
            ChangedFile(filename = "README.md", status = "add", additions = 2, deletions = 0,
                patch = "@@ -0,0 +1,2 @@\n+second file\n+中文内容"),
        )
        openCrossRepoPull()
        waitForText("文件")
        composeRule.onNodeWithText("文件").performClick()
        waitForText("README.md")
        val requestsBefore = pullFileRequests.get()
        composeRule.onNodeWithText("modify · +1 / -0").performClick()
        composeRule.onNodeWithText("-old line").assertIsDisplayed()
        composeRule.onNodeWithText("+new line").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("返回文件列表").performClick()
        composeRule.onNodeWithText("add · +2 / -0").performClick()
        composeRule.onNodeWithText("+second file").assertIsDisplayed()
        composeRule.onNodeWithText("+中文内容").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("返回文件列表").performClick()
        composeRule.onAllNodesWithText("README.md").assertCountEquals(2)
        assertEquals(requestsBefore, pullFileRequests.get())
    }

    @Test
    fun repositoryScanContinuesAcrossMainTabsAndBackgroundPausesPendingQueries() {
        extraPullRepositories = 20
        openCrossRepoPull(waitForAllPulls = false)
        waitForText("文件")
        composeRule.waitForIdle()
        val detailCount = pullQueries.size
        assertTrue(detailCount < 44)
        composeRule.waitUntil(timeoutMillis = 5_000L) { pullQueries.size > detailCount }
        composeRule.onNodeWithText("文件").assertIsDisplayed()

        scenario!!.moveToState(Lifecycle.State.CREATED)
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        val pausedCount = pullQueries.size
        // 详情不暂停扫描；应用退到后台仍必须停止消耗列表请求配额。
        Thread.sleep(1_600L)
        assertEquals(pausedCount, pullQueries.size)
        assertTrue(pausedCount < 44)
        scenario!!.moveToState(Lifecycle.State.RESUMED)
        waitForText("文件")
        composeRule.waitUntil(timeoutMillis = 5_000L) { pullQueries.size > pausedCount }
        composeRule.onNodeWithContentDescription("返回").performClick()
        waitForText("跨仓 PR 回归")
        assertEquals("成功读取的第一页不能重新扫描", 1,
            pullQueries.count { it.repoPath == "fixture/fork" && it.authors == "fixture-user" && it.state == "all" })

        composeRule.onNodeWithText("首页").performClick()
        composeRule.waitForIdle()
        val homeCount = pullQueries.size
        composeRule.waitUntil(timeoutMillis = 5_000L) { pullQueries.size > homeCount }
    }

    @Test
    fun collaborationDefaultsToOpenAndFiltersMixedPullPagesLocally() {
        crossRepoPullEnabled = true
        paginatedOpenPulls = true
        fixture.grantedSessions += "account-session-a"
        authorize("a")
        launchActivity()
        waitForText("协作")
        composeRule.onNodeWithText("协作").performClick()
        waitForText("开启 Issue 回归")
        composeRule.onNodeWithText("开启").assertIsSelected()
        composeRule.onNodeWithText("关闭").assertIsNotSelected()
        composeRule.onNodeWithText("关闭 Issue 回归").assertDoesNotExist()
        composeRule.onNodeWithText("开启").performClick()
        composeRule.onNodeWithText("关闭").performClick()
        waitForText("关闭 Issue 回归")
        composeRule.onNodeWithText("开启 Issue 回归").assertDoesNotExist()

        composeRule.onNodeWithText("PR").performClick()
        waitForText("跨仓 PR 回归")
        composeRule.onNodeWithText("开启").assertIsSelected()
        composeRule.onNodeWithText("关闭").assertIsNotSelected()
        composeRule.waitUntil(timeoutMillis = 8_000L) { pullQueries.size == 5 }
        assertTrue(pullQueries.all { it.state == "all" })
        assertEquals(listOf(1, 1, 1, 1, 2), pullQueries.map { it.page })
        composeRule.onNodeWithText("关闭 PR 回归").assertDoesNotExist()
        composeRule.onNodeWithText("合并 PR 回归").assertDoesNotExist()
        // 新增时间筛选后，小屏上的状态按钮需要先横向滚动到可见位置。
        composeRule.onNodeWithText("开启").performScrollTo().performClick()
        composeRule.onNodeWithText("关闭").performScrollTo().performClick()
        composeRule.onNodeWithText("关闭").assertIsSelected()
        waitForText("关闭 PR 回归")
        composeRule.onNodeWithText("合并 PR 回归").assertIsDisplayed()
        composeRule.onNodeWithText("跨仓 PR 回归").assertDoesNotExist()
        assertEquals("切换状态筛选不新增查询", 5, pullQueries.size)
    }

    private fun openCrossRepoPull(waitForAllPulls: Boolean = true) {
        crossRepoPullEnabled = true
        fixture.grantedSessions += "account-session-a"
        authorize("a")
        launchActivity()
        waitForText("协作")
        composeRule.onNodeWithText("协作").performClick()
        waitForText("PR")
        composeRule.onNodeWithText("PR").performClick()
        waitForText("跨仓 PR 回归")
        composeRule.onNodeWithText("我创建的").performClick()
        composeRule.onNodeWithText("跨仓 PR 回归").assertIsDisplayed()
        composeRule.onNodeWithText("fixture/upstream").assertIsDisplayed()
        if (waitForAllPulls) composeRule.waitUntil(timeoutMillis = 5_000L) { pullQueries.size >= 4 }
        composeRule.onNodeWithText("跨仓 PR 回归").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) { pullDetailPaths.isNotEmpty() }
    }

    private fun crossRepoPull() = PullRequest(number = "2", title = "跨仓 PR 回归", state = "open",
        updated_at = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.ROOT).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(java.util.Date()),
        author = User(username = "fixture-user"), repo = RepoInfo(path = "fixture/upstream"),
        head = PullRef(ref = "refs/heads/feature", repo = RepoInfo(path = "fixture/fork")),
        base = PullRef(ref = "refs/heads/main", repo = RepoInfo(path = "fixture/upstream")))

    private data class PullQuery(val repoPath: String, val state: String?, val authors: String?, val assignees: String?,
        val page: Int, val updatedTimeBegin: String?)

    private data class CommentWrite(val method: String, val repoPath: String, val number: Int, val request: CreateCommentRequest)

    @Test
    fun issueNpcWorkModeKeepsTheSelectionAfterSendingAndRefreshing() {
        crossRepoPullEnabled = true
        fixture.grantedSessions += "account-session-a"
        authorize("a")
        launchActivity()
        waitForText("协作")
        composeRule.onNodeWithText("协作").performClick()
        waitForText("开启 Issue 回归")
        composeRule.onNodeWithText("开启 Issue 回归").performClick()
        verifyNpcCommentSubmission("createIssueComment", 1)
    }

    @Test
    fun pullNpcWorkModeKeepsTheSelectionAfterSendingAndRefreshing() {
        openCrossRepoPull()
        composeRule.onNodeWithText("评论").performClick()
        verifyNpcCommentSubmission("createPullComment", 2, switchTabs = true)
    }

    private fun verifyNpcCommentSubmission(method: String, number: Int, switchTabs: Boolean = false) {
        waitForText("NPC 替我上班")
        val body = "@CodeBuddy 请修复测试问题"
        composeRule.onNodeWithText("NPC 替我上班").assertIsOff().performClick().assertIsOn()
        composeRule.onNode(hasSetTextAction()).performTextInput(body)
        if (switchTabs) {
            composeRule.onNodeWithText("概览").performClick()
            composeRule.onNodeWithText("评论").performClick()
        }
        scenario!!.moveToState(Lifecycle.State.CREATED)
        scenario!!.moveToState(Lifecycle.State.RESUMED)
        scenario!!.recreate()
        waitForText("NPC 替我上班")
        composeRule.onNodeWithText("NPC 替我上班").assertIsOn()
        composeRule.onNode(hasSetTextAction()).assert(hasText(body))
        assertTrue("仅切换选项和恢复页面不能发送评论", commentWrites.isEmpty())

        commentWriteForbidden = true
        composeRule.onNodeWithContentDescription("发送评论").assertIsEnabled().performClick()
        composeRule.waitUntil(5_000L) { commentWrites.size == 1 }
        composeRule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("需要仓库开发者及以上权限", substring = true))
        composeRule.onNodeWithText("repo-notes:rw", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("NPC 替我上班").assertIsOn()
        composeRule.onNode(hasSetTextAction()).assert(hasText(body))

        commentWriteForbidden = false
        val responseGate = CompletableDeferred<Unit>()
        commentWriteGate = responseGate
        composeRule.onNodeWithContentDescription("发送评论").assertIsEnabled().performClick()
        composeRule.waitUntil(5_000L) { commentWrites.size == 2 }
        scenario!!.recreate()
        waitForText("NPC 替我上班")
        composeRule.onNodeWithText("NPC 替我上班").assertIsOn().assertIsNotEnabled()
        responseGate.complete(Unit)
        commentWriteGate = null
        composeRule.waitUntil(5_000L) {
            composeRule.onNode(hasSetTextAction()).fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text.isEmpty()
        }
        composeRule.onNodeWithText("NPC 替我上班").assertIsOn()
        val refreshDescription = if (switchTabs) "刷新评论" else "刷新 Issue"
        composeRule.onNodeWithContentDescription(refreshDescription).assertIsEnabled().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("NPC 替我上班").assertIsOn()
        scenario!!.moveToState(Lifecycle.State.CREATED)
        scenario!!.moveToState(Lifecycle.State.RESUMED)
        scenario!!.recreate()
        waitForText("NPC 替我上班")
        composeRule.onNodeWithText("NPC 替我上班").assertIsOn()
        if (switchTabs) {
            composeRule.onNodeWithText("概览").performClick()
            composeRule.onNodeWithText("评论").performClick()
            composeRule.onNodeWithText("NPC 替我上班").assertIsOn()
        }
        // 已确认的旧响应不能在重建后清掉下一份相同草稿。
        composeRule.onNode(hasSetTextAction()).performTextInput(body)
        scenario!!.recreate()
        waitForText("NPC 替我上班")
        composeRule.onNode(hasSetTextAction()).assert(hasText(body))
        composeRule.onNodeWithContentDescription("发送评论").assertIsEnabled().performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onNode(hasSetTextAction()).fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text.isEmpty()
        }
        composeRule.onNodeWithText("NPC 替我上班").assertIsOn().performClick()
        composeRule.onNode(hasSetTextAction()).performTextReplacement("普通评论")
        composeRule.onNodeWithContentDescription("发送评论").assertIsEnabled().performClick()
        composeRule.waitUntil(5_000L) { commentWrites.size == 4 }
        assertEquals(listOf(true, true, true, false), commentWrites.map { it.request.workMode })
        assertEquals(listOf(body, body, body, "普通评论"), commentWrites.map { it.request.body })
        assertTrue(commentWrites.all { it.method == method && it.repoPath == "fixture/upstream" && it.number == number })
        composeRule.waitUntil(5_000L) {
            composeRule.onNode(hasSetTextAction()).fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text.isEmpty()
        }
        composeRule.onNodeWithText("NPC 替我上班").assertIsOff()
        composeRule.onNodeWithContentDescription(refreshDescription).assertIsEnabled().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("NPC 替我上班").assertIsOff()
        // 离开详情后重新进入，新的评论草稿仍默认关闭工作模式。
        composeRule.onNodeWithText("NPC 替我上班").performClick()
        composeRule.onNodeWithContentDescription("返回").performClick()
        val detailTitle = if (switchTabs) "跨仓 PR 回归" else "开启 Issue 回归"
        waitForText(detailTitle)
        composeRule.onNodeWithText(detailTitle).performClick()
        if (switchTabs) composeRule.onNodeWithText("评论").performClick()
        waitForText("NPC 替我上班")
        composeRule.onNodeWithText("NPC 替我上班").assertIsOff()
    }

    @Test
    fun sameAccountOnNewInstallationRestoresGrantWithoutInvitation() {
        fixture.grantedSessions += "account-session-a"
        authorize("a")
        launchActivity()
        waitForText("协作")
        val previousId = app.installationIdStore.getOrCreate()
        val accountGeneration = app.oauthManager.accountGeneration.value
        assertTrue(fixture.requests.any { it.installationId == previousId })
        scenario?.close()
        scenario = null
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()

        // 只移除隔离测试包的安装标识；真实 Store 生成新值，账号凭据和服务端资格保留。
        installationIdToRestore = previousId
        check(installationPreferences().edit().remove("installation_id").commit())
        val replacementId = app.installationIdStore.getOrCreate()
        assertNotEquals(previousId, replacementId)
        assertTrue(InstallationIdGenerator.isValid(replacementId))
        replaceApplicationField("updateRepository", UpdateRepository(
            api = fixture,
            installationIdProvider = app.installationIdStore,
            accountSessionProvider = app.oauthManager,
        ))
        launchActivity()
        waitForText("协作")
        composeRule.onNodeWithText("协作").assertIsDisplayed()
        composeRule.onNodeWithText("邀请码").assertDoesNotExist()
        assertRegistrationUsedAccountSession("a")
        assertEquals(replacementId, fixture.requests.last().installationId)
        assertEquals(accountGeneration, app.oauthManager.accountGeneration.value)
        assertNull(app.installationIdStore.getAlphaInvitation())
    }

    @Test
    fun revokedAccountGrantIsBlockedWhenActivityReturnsToForeground() {
        fixture.grantedSessions += "account-session-a"
        authorize("a")
        launchActivity()
        waitForText("协作")
        val registrationCount = fixture.requests.size
        val accountGeneration = app.oauthManager.accountGeneration.value
        scenario!!.moveToState(Lifecycle.State.CREATED)
        fixture.grantedSessions.clear()
        scenario!!.moveToState(Lifecycle.State.RESUMED)

        waitForText("邀请码")
        composeRule.onNodeWithText("认领 Alpha 资格").assertIsDisplayed()
        composeRule.onNodeWithText("邀请码").assertIsDisplayed()
        composeRule.onNodeWithText("协作").assertDoesNotExist()
        assertTrue(fixture.requests.size > registrationCount)
        assertRegistrationUsedAccountSession("a")
        assertTrue(app.oauthManager.isLoggedIn)
        assertEquals(accountGeneration, app.oauthManager.accountGeneration.value)
        assertNull(app.installationIdStore.getAlphaInvitation())
    }

    @Test
    fun returningFromExternalPickerKeepsTheDetailPageAndCommentDraft() {
        openCrossRepoPull()
        composeRule.onNodeWithText("评论").performClick()
        waitForText("输入评论，@ 提及用户或 NPC")
        composeRule.onNodeWithText("输入评论，@ 提及用户或 NPC").performTextInput("附件选择前的草稿")
        composeRule.onNodeWithText("NPC 替我上班").performClick()
        repeat(3) {
            val registrations = fixture.authenticatedRegistrations.size
            scenario!!.moveToState(Lifecycle.State.CREATED)
            scenario!!.moveToState(Lifecycle.State.RESUMED)
            composeRule.waitUntil(timeoutMillis = 5_000L) { fixture.authenticatedRegistrations.size > registrations }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("附件选择前的草稿").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("添加附件").assertIsDisplayed()
            composeRule.onNodeWithText("NPC 替我上班").assertIsOn()
            assertEquals(AlphaEligibilityState.Eligible, app.updateRepository.alphaEligibility.value)
        }
    }

    @Test
    fun authenticatedAccountWithoutGrantShowsClaimAndDoesNotLoadNpc() {
        authorize("a")
        launchActivity()
        waitForText("邀请码")
        composeRule.onNodeWithText("邀请码").assertIsDisplayed()
        composeRule.onNodeWithText("认领 Alpha 资格").assertIsDisplayed()
        composeRule.onNodeWithText("协作").assertDoesNotExist()
        assertRegistrationUsedAccountSession("a")
        assertEquals(0, npcRequests.get())
    }

    @Test
    fun unqualifiedAccountCanExitWithButtonAndAuthorizeAgainDuringConcurrentReset() {
        val oauth = OAuthFixture(::fixtureToken)
        originalOAuthProvider = replaceOAuthProvider(oauth)
        assertTrue(fixture.grantedSessions.isEmpty())
        authorize("a")
        val resetCount = AtomicInteger()
        val repository = app.updateRepository
        generationResetScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        generationResetJob = generationResetScope!!.launch(start = CoroutineStart.UNDISPATCHED) {
            app.oauthManager.accountGeneration.drop(1).collect {
                // 与 Application 的后台代次订阅并行，覆盖主线程退出与后台重置同时发生。
                repository.resetAccount()
                resetCount.incrementAndGet()
            }
        }
        launchActivity()

        for ((index, account) in listOf("a", "b", "c").withIndex()) {
            waitForText("邀请码")
            composeRule.onNodeWithText("协作").assertDoesNotExist()
            assertEquals(AlphaEligibilityState.Ineligible, repository.alphaEligibility.value)
            assertRegistrationUsedAccountSession(account)
            val generation = app.oauthManager.accountGeneration.value

            // 使用真实点击和真实 AuthViewModel.logout，不以测试线程直接清除会话替代。
            composeRule.onNodeWithText("退出并切换账号").assertIsEnabled().performClick()
            waitForText("欢迎使用 CNB")
            composeRule.onNodeWithText("使用 CNB 账号授权登录").assertIsEnabled()
            composeRule.onNodeWithText("邀请码").assertDoesNotExist()
            assertFalse(app.oauthManager.isLoggedIn)
            assertNull(app.tokenStore.accessToken)
            assertNull(app.tokenStore.refreshToken)
            assertNull(app.tokenStore.readAccountSession())
            assertEquals(AlphaEligibilityState.SignedOut, repository.alphaEligibility.value)
            assertNull(repository.eligibleAccountGeneration.value)
            assertEquals(generation + 1L, app.oauthManager.accountGeneration.value)
            composeRule.waitUntil(timeoutMillis = 5_000L) { oauth.revocations.size >= (index + 1) * 2 }
            oauth.revocations.takeLast(2).forEach {
                assertEquals("account-session-$account", it.accountSession)
                assertTrue(it.token.endsWith("-$account"))
            }

            oauth.nextAccount = listOf("b", "c", "d")[index]
            oauth.authorizationReady = false
            composeRule.onNodeWithText("使用 CNB 账号授权登录").performClick()
            waitForText("选择一种方式完成授权")
            composeRule.onNodeWithText("等待 CNB 授权").assertIsDisplayed()
            assertEquals(index + 1, oauth.authorizationRequests.get())
            assertFalse(app.oauthManager.isLoggedIn)
            oauth.authorizationReady = true
            waitForText("邀请码")
            assertTrue(app.oauthManager.isLoggedIn)
            assertEquals(generation + 2L, app.oauthManager.accountGeneration.value)
            assertRegistrationUsedAccountSession(oauth.nextAccount)
            assertEquals(AlphaEligibilityState.Ineligible, repository.alphaEligibility.value)
            assertNull(repository.eligibleAccountGeneration.value)
            composeRule.onNodeWithText("协作").assertDoesNotExist()
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) { resetCount.get() >= 6 }
        assertEquals(6, oauth.revocations.size)
        assertNull(app.installationIdStore.getAlphaInvitation())
    }

    @Test
    fun successfulCnbLoginWithProfileFailureShowsRecoveryWithoutInvitation() {
        app.oauthManager.persistToken(TokenResponse(
            accessToken = "cnb-fixture-access-a", refreshToken = "cnb-fixture-refresh-a",
            expiresIn = 28_800L, tokenType = "bearer", scope = "account-profile:r",
            accountSessionDelivery = AccountSessionDelivery.Failed(
                AccountSessionDeliveryError.PROFILE_REQUIRED,
            ),
        ))
        app.updateRepository.resetAccount()
        launchActivity()
        waitForText("账号身份验证缺少资料访问权限", substring = true)
        composeRule.onNodeWithText("账号身份验证缺少资料访问权限", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("邀请码").assertDoesNotExist()
        composeRule.onNodeWithText("协作").assertDoesNotExist()
        assertTrue(app.oauthManager.isLoggedIn)
        assertEquals(0, fixture.requests.size)
        assertEquals(0, npcRequests.get())
    }

    @Test
    fun switchingAccountCannotInheritPreviousAccountsGrant() {
        fixture.grantedSessions += "account-session-a"
        authorize("a")
        launchActivity()
        waitForText("协作")
        scenario?.close()
        scenario = null
        // 同步清除会话但不调用真实 revoke；伪造测试 token 不允许发给生产 OAuth 服务。
        app.oauthManager.clearLocalSession()
        app.apiRepository.clearSessionCache()
        authorize("b")
        launchActivity()
        waitForText("邀请码")
        composeRule.onNodeWithText("邀请码").assertIsDisplayed()
        composeRule.onNodeWithText("协作").assertDoesNotExist()
        assertRegistrationUsedAccountSession("b")
        assertNull(app.installationIdStore.getAlphaInvitation())
    }

    private fun authorize(account: String) {
        assertTrue(app.oauthManager.persistToken(fixtureToken(account)))
        app.updateRepository.resetAccount()
    }

    private fun fixtureToken(account: String) = TokenResponse(
        accessToken = "cnb-fixture-access-$account", refreshToken = "cnb-fixture-refresh-$account",
        expiresIn = 28_800L, tokenType = "bearer", scope = "account-profile:r",
        accountSessionDelivery = AccountSessionDelivery.Available("account-session-$account", 3_600L),
    )

    private fun launchActivity() {
        scenario = ActivityScenario.launch(Intent(app, MainActivity::class.java))
        if (originalOAuthProvider != null) {
            scenario!!.onActivity { activity ->
                authScopeJob = ViewModelProvider(activity, AuthViewModelFactory(app))[AuthViewModel::class.java]
                    .viewModelScope.coroutineContext[Job]
            }
        }
    }

    private fun waitForText(text: String, substring: Boolean = false) {
        try {
            composeRule.waitUntil(timeoutMillis = 15_000L) {
                composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (error: Throwable) {
            runCatching { composeRule.onRoot(useUnmergedTree = true).printToLog("CNBEligibilityTest") }
            throw error
        }
    }

    private fun assertRegistrationUsedAccountSession(account: String) {
        assertTrue(fixture.requests.isNotEmpty())
        val registration = fixture.requests.last()
        assertEquals("Bearer account-session-$account", registration.authorization)
        assertFalse(registration.authorization.orEmpty().contains("cnb-fixture"))
        assertNull(registration.body.invitationCode)
        assertEquals(app.installationIdStore.getOrCreate(), registration.installationId)
    }

    /** 反射只存在于 androidTest；生产应用没有测试后端、mock 开关或绕过资格的入口。 */
    private fun replaceApplicationField(name: String, value: Any) {
        CNBApplication::class.java.getDeclaredField(name).apply { isAccessible = true }.set(app, value)
    }

    /** 仅测试替换 OAuth 协议适配器，真实会话存储、MainActivity 和 logout 流程保持运行。 */
    private fun replaceOAuthProvider(provider: OAuthProvider): OAuthProvider {
        check(app.packageName.endsWith(".eligibilitytest"))
        return OAuthManager::class.java.getDeclaredField("provider").apply { isAccessible = true }.let { field ->
            val previous = field.get(app.oauthManager) as OAuthProvider
            field.set(app.oauthManager, provider)
            previous
        }
    }

    /** 只操作隔离测试包的真实加密 Store，不为生产代码增加测试入口。 */
    private fun installationPreferences(): SharedPreferences {
        check(app.packageName.endsWith(".eligibilitytest"))
        return InstallationIdStore::class.java.getDeclaredField("preferences")
            .apply { isAccessible = true }.get(app.installationIdStore) as SharedPreferences
    }

    private class OAuthFixture(private val tokenForAccount: (String) -> TokenResponse) : OAuthProvider {
        val authorizationRequests = AtomicInteger()
        val revocations = CopyOnWriteArrayList<Revocation>()
        @Volatile var nextAccount = "b"
        @Volatile var authorizationReady = false

        override fun requestDeviceAuthorization(): DeviceAuthorization {
            val request = authorizationRequests.incrementAndGet()
            return DeviceAuthorization(
                userCode = "FIXTURE-$request", verificationUri = "https://auth.example/device",
                verificationUriComplete = "https://auth.example/device?user_code=FIXTURE-$request",
                expiresInSeconds = 600L, intervalSeconds = 1L,
                transaction = OAuthTransaction.Broker("fixture-device-$request", "fixture-poll-$request"),
            )
        }

        override fun pollDeviceToken(authorization: DeviceAuthorization): DeviceTokenResult =
            if (authorizationReady) DeviceTokenResult.Authorized(tokenForAccount(nextAccount)) else DeviceTokenResult.Pending()

        override fun cancelDeviceAuthorization(authorization: DeviceAuthorization) = Unit

        override fun refreshToken(refreshToken: String): TokenResponse {
            check(refreshToken.startsWith("cnb-fixture-refresh-"))
            return tokenForAccount(refreshToken.removePrefix("cnb-fixture-refresh-"))
        }

        override fun revokeToken(token: String, tokenTypeHint: String, accountSessionToken: String?) {
            check(token.startsWith("cnb-fixture-"))
            revocations += Revocation(token, accountSessionToken)
        }
    }

    private data class Revocation(val token: String, val accountSession: String?)

    private class UpdateFixture : UpdateApiService {
        val grantedSessions = CopyOnWriteArrayList<String>()
        val requests = CopyOnWriteArrayList<Registration>()
        val registrationResponses = ConcurrentLinkedQueue<Response<InstallationRegistrationResponse>>()
        var firstRegistrationBarrier: CompletableDeferred<Unit>? = null
        val authenticatedRegistrations: List<Registration> get() = requests.filter { it.authorization != null }

        override suspend fun registerInstallation(
            appId: String, appHeader: String, installationId: String,
            request: InstallationRegistrationRequest, authorization: String?,
        ): Response<InstallationRegistrationResponse> {
            check(appId == AppIdentity.cnbAppId && appHeader == AppIdentity.cnbAppId)
            check(authorization == null || authorization.startsWith("Bearer account-session-"))
            requests += Registration(authorization, installationId, request, SystemClock.elapsedRealtime())
            if (authorization != null) {
                if (authenticatedRegistrations.size == 1) firstRegistrationBarrier?.await()
                registrationResponses.poll()?.let { return it }
            }
            val channels = buildList {
                add(ChannelEligibility("release", "public"))
                if (authorization?.removePrefix("Bearer ") in grantedSessions) add(ChannelEligibility("alpha", "invitation"))
            }
            return Response.success(InstallationRegistrationResponse(
                status = "registered", appId = appId, installationStatus = "active", eligibleChannels = channels,
            ))
        }

        override suspend fun check(
            appId: String, appHeader: String, installationId: String, platform: String, channel: String,
            versionCode: Long, abi: String?, authorization: String?,
        ): Response<UpdateCheckResponse> {
            check(channel == "release" || authorization?.startsWith("Bearer account-session-") == true)
            return Response.success(UpdateCheckResponse(
                schemaVersion = 1, appId = appId, packageName = BuildConfig.APPLICATION_ID,
                platform = platform, channel = channel, channelEligible = true, currentVersionCode = versionCode,
            ))
        }
    }

    private data class Registration(
        val authorization: String?, val installationId: String, val body: InstallationRegistrationRequest,
        val startedAtMillis: Long,
    )

    private fun registrationError(status: Int, retryAfter: String? = null): Response<InstallationRegistrationResponse> {
        val raw = okhttp3.Response.Builder()
            .request(okhttp3.Request.Builder().url("https://auth.example.test/").build())
            .protocol(okhttp3.Protocol.HTTP_1_1).code(status).message("fixture failure")
            .apply { retryAfter?.let { header("Retry-After", it) } }.build()
        return Response.error("{\"error\":\"service_unavailable\"}".toResponseBody("application/json".toMediaType()), raw)
    }
}
