package top.maimaioo.cnbapp.android.repository

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import top.maimaioo.cnbapp.android.auth.AccountSessionProvider
import top.maimaioo.cnbapp.android.auth.InstallationIdProvider
import top.maimaioo.cnbapp.android.auth.StoredAccountSession
import top.maimaioo.cnbapp.android.data.model.ChannelEligibility
import top.maimaioo.cnbapp.android.data.model.InstallationRegistrationRequest
import top.maimaioo.cnbapp.android.data.model.InstallationRegistrationResponse
import top.maimaioo.cnbapp.android.data.model.UpdateCheckResponse
import top.maimaioo.cnbapp.android.network.UpdateApiService

/** 退出时模拟凭据锁争用，所有等待均有边界并在失败后释放锁、回收测试线程。 */
class AccountResetConcurrencyTest {
    @Test
    fun resetWaitingForCredentialsDoesNotBlockRepositoryStateLock() {
        val provider = ControlledAccountProvider()
        val repository = repository(provider)
        val repositoryLock = repositoryStateLock(repository)
        val credentialsReadStarted = CountDownLatch(1)
        val repositoryLockAcquired = CountDownLatch(1)
        val errors = ConcurrentLinkedQueue<Throwable>()
        val resetWorker = worker("blocked-credentials-reset", errors) { repository.resetAccount() }
        val stateProbe = worker("repository-lock-probe", errors) {
            synchronized(repositoryLock) { repositoryLockAcquired.countDown() }
        }

        try {
            synchronized(provider.credentialsMonitor) {
                provider.switchAccount(loggedIn = false)
                provider.readStarted = credentialsReadStarted
                resetWorker.start()
                assertTrue("后台重置没有进入凭据读取", credentialsReadStarted.await(WAIT_SECONDS, TimeUnit.SECONDS))
                // 模拟退出监听再次访问仓库锁；不能为测试在当前线程重复拿锁而形成真实死锁。
                stateProbe.start()
                assertTrue(
                    "等待凭据锁的后台重置仍持有仓库锁，会让退出监听发生锁反转",
                    repositoryLockAcquired.await(WAIT_SECONDS, TimeUnit.SECONDS),
                )
            }
        } finally {
            // synchronized 退出后先释放凭据锁，再等待两个线程；旧实现失败也能正常结束。
            provider.readStarted = null
            joinWorkers(resetWorker, stateProbe)
        }
        assertNoWorkerFailures(errors)
        assertEquals(AlphaEligibilityState.SignedOut, repository.alphaEligibility.value)
        assertNull(repository.eligibleAccountGeneration.value)
    }

    @Test
    fun delayedOldAccountSnapshotCannotReplaceNewAccountEligibility() {
        val provider = ControlledAccountProvider()
        val repository = repository(provider)
        val oldReadStarted = CountDownLatch(1)
        val releaseOldRead = CountDownLatch(1)
        val newResetFinished = CountDownLatch(1)
        val errors = ConcurrentLinkedQueue<Throwable>()
        val oldReset = worker("old-account-reset", errors) { repository.resetAccount() }
        val newReset = worker("new-account-reset", errors) {
            try {
                repository.resetAccount()
            } finally {
                newResetFinished.countDown()
            }
        }

        try {
            provider.switchAccount(loggedIn = false)
            provider.pausedReader = PausedReader(oldReset.name, oldReadStarted, releaseOldRead)
            oldReset.start()
            assertTrue("旧代次没有开始读取登录快照", oldReadStarted.await(WAIT_SECONDS, TimeUnit.SECONDS))
            provider.switchAccount(loggedIn = true)
            newReset.start()
            assertTrue("新账号重置被旧快照阻塞", newResetFinished.await(WAIT_SECONDS, TimeUnit.SECONDS))
            assertNoWorkerFailures(errors)
            assertEquals(AlphaEligibilityState.NotChecked, repository.alphaEligibility.value)
            runBlocking { repository.verifyAlphaEligibility() }
            assertEquals(AlphaEligibilityState.Eligible, repository.alphaEligibility.value)
            assertEquals(2L, repository.eligibleAccountGeneration.value)

            releaseOldRead.countDown()
            joinWorkers(oldReset, newReset)
            assertNoWorkerFailures(errors)
            assertEquals("旧 SignedOut 快照覆盖了新账号资格", AlphaEligibilityState.Eligible, repository.alphaEligibility.value)
            assertEquals(2L, repository.eligibleAccountGeneration.value)
        } finally {
            releaseOldRead.countDown()
            provider.pausedReader = null
            joinWorkers(oldReset, newReset)
        }
    }

    /** 只探测锁是否可用，不修改仓库内部状态；对应实机 ANR 中的第二把 monitor。 */
    private fun repositoryStateLock(repository: UpdateRepository): Any =
        requireNotNull(UpdateRepository::class.java.getDeclaredField("stateLock").apply { isAccessible = true }.get(repository))

    private fun worker(name: String, errors: ConcurrentLinkedQueue<Throwable>, action: () -> Unit) = Thread({
        try {
            action()
        } catch (failure: Throwable) {
            errors.add(failure)
        }
    }, name).apply { isDaemon = true }

    private fun joinWorkers(vararg workers: Thread) {
        for (worker in workers) {
            worker.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS))
            assertFalse("测试线程 ${worker.name} 未结束", worker.isAlive)
        }
    }

    private fun assertNoWorkerFailures(errors: ConcurrentLinkedQueue<Throwable>) {
        errors.peek()?.let { throw AssertionError("后台测试线程失败", it) }
    }

    private data class PausedReader(val threadName: String, val started: CountDownLatch, val release: CountDownLatch)

    private class ControlledAccountProvider : AccountSessionProvider {
        val credentialsMonitor = Any()
        private val generation = MutableStateFlow(0L)
        private var loggedIn = true
        @Volatile var readStarted: CountDownLatch? = null
        @Volatile var pausedReader: PausedReader? = null
        override val accountGeneration: StateFlow<Long> = generation
        override val isLoggedIn: Boolean
            get() {
                readStarted?.countDown()
                val snapshot = synchronized(credentialsMonitor) { loggedIn }
                pausedReader?.takeIf { it.threadName == Thread.currentThread().name }?.let { pause ->
                    pause.started.countDown()
                    check(pause.release.await(WAIT_SECONDS * 3L, TimeUnit.SECONDS)) { "旧快照测试未释放" }
                }
                return snapshot
            }

        fun switchAccount(loggedIn: Boolean) = synchronized(credentialsMonitor) {
            this.loggedIn = loggedIn
            generation.value += 1L
        }

        override suspend fun requireAccountSession(forceRefresh: Boolean) =
            StoredAccountSession("example-account-session", Long.MAX_VALUE)
    }

    private fun repository(provider: AccountSessionProvider) = UpdateRepository(
        api = EligibleFixtureApi(),
        installationIdProvider = object : InstallationIdProvider {
            override fun getOrCreate() = "example-installation-id"
        },
        accountSessionProvider = provider,
        currentVersionCode = 14L, currentVersionName = "0.1.14-alpha.1",
        appId = "cnb-android-app", packageName = "top.maimaioo.cnbapp.android", abi = "arm64-v8a",
        allowedDownloadHosts = setOf("download.example.com"), updateChannel = "alpha",
    )

    private class EligibleFixtureApi : UpdateApiService {
        override suspend fun registerInstallation(
            appId: String, appHeader: String, installationId: String,
            request: InstallationRegistrationRequest, authorization: String?,
        ): Response<InstallationRegistrationResponse> = Response.success(InstallationRegistrationResponse(
            status = "registered", appId = "cnb-android-app", installationStatus = "active",
            eligibleChannels = listOf(ChannelEligibility("release", "public"), ChannelEligibility("alpha", "invitation")),
        ))

        override suspend fun check(
            appId: String, appHeader: String, installationId: String, platform: String,
            channel: String, versionCode: Long, abi: String?, authorization: String?,
        ): Response<UpdateCheckResponse> = error("账号重置测试不应请求版本检查")
    }

    private companion object { const val WAIT_SECONDS = 2L }
}
