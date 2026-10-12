package top.maimaioo.cnbapp.android.auth

import android.content.Intent
import android.content.SharedPreferences
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToLog
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Response
import top.maimaioo.cnbapp.android.AppIdentity
import top.maimaioo.cnbapp.android.BuildConfig
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.MainActivity
import top.maimaioo.cnbapp.android.data.model.ChannelEligibility
import top.maimaioo.cnbapp.android.data.model.InstallationRegistrationRequest
import top.maimaioo.cnbapp.android.data.model.InstallationRegistrationResponse
import top.maimaioo.cnbapp.android.data.model.UpdateCheckResponse
import top.maimaioo.cnbapp.android.data.model.User
import top.maimaioo.cnbapp.android.network.CNBApiService
import top.maimaioo.cnbapp.android.network.UpdateApiService
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import top.maimaioo.cnbapp.android.repository.UpdateRepository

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
    private val npcRequests = AtomicInteger()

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
        fixture = UpdateFixture()
        val cnb = Proxy.newProxyInstance(
            CNBApiService::class.java.classLoader,
            arrayOf(CNBApiService::class.java),
        ) { _, method, arguments ->
            when (method.name) {
                "getCurrentUser", "getUser" -> User(id = 1234L, username = "fixture-user", nickname = "Fixture User")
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
        scenario?.close()
        scenario = null
        if (::app.isInitialized) {
            app.stopNpcPreloading()
            installationIdToRestore?.let { previousId ->
                check(installationPreferences().edit().putString("installation_id", previousId).commit())
            }
            installationIdToRestore = null
            app.oauthManager.clearLocalSession()
            app.installationIdStore.clearAlphaInvitation()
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
        assertTrue(app.oauthManager.persistToken(TokenResponse(
            accessToken = "cnb-fixture-access-$account", refreshToken = "cnb-fixture-refresh-$account",
            expiresIn = 28_800L, tokenType = "bearer", scope = "account-profile:r",
            accountSessionDelivery = AccountSessionDelivery.Available("account-session-$account", 3_600L),
        )))
        app.updateRepository.resetAccount()
    }

    private fun launchActivity() {
        scenario = ActivityScenario.launch(Intent(app, MainActivity::class.java))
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

    /** 只操作隔离测试包的真实加密 Store，不为生产代码增加测试入口。 */
    private fun installationPreferences(): SharedPreferences {
        check(app.packageName.endsWith(".eligibilitytest"))
        return InstallationIdStore::class.java.getDeclaredField("preferences")
            .apply { isAccessible = true }.get(app.installationIdStore) as SharedPreferences
    }

    private class UpdateFixture : UpdateApiService {
        val grantedSessions = CopyOnWriteArrayList<String>()
        val requests = CopyOnWriteArrayList<Registration>()

        override suspend fun registerInstallation(
            appId: String, appHeader: String, installationId: String,
            request: InstallationRegistrationRequest, authorization: String?,
        ): Response<InstallationRegistrationResponse> {
            check(appId == AppIdentity.cnbAppId && appHeader == AppIdentity.cnbAppId)
            check(authorization?.startsWith("Bearer account-session-") == true)
            requests += Registration(authorization, installationId, request)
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
    )
}
