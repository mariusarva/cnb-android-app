package top.maimaioo.cnbapp.android.repository

import java.lang.reflect.Proxy
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.resume
import kotlin.coroutines.startCoroutine
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.maimaioo.cnbapp.android.data.model.NpcStarredRepo
import top.maimaioo.cnbapp.android.network.CNBApiService

/** 前台资格重验取消预热后，恢复资格应立即续载，旧请求也不能清除新任务的加载状态。 */
class NpcCatalogCancellationTest {
    @Test
    fun cancelledPreloadCanRestartBeforeRefreshInterval() = runBlocking {
        withTimeout(5_000) {
            val firstStarted = CompletableDeferred<Unit>()
            val secondStarted = CompletableDeferred<Unit>()
            var requests = 0
            val repository = NpcCatalogRepository(starredApi {
                when (++requests) {
                    1 -> firstStarted.complete(Unit)
                    2 -> secondStarted.complete(Unit)
                    else -> error("取消恢复不应重复发起 Star 请求")
                }
                awaitCancellation()
            })
            val first = launch { repository.load() }
            var second: Job? = null
            try {
                firstStarted.await()
                assertTrue(repository.state.value.loading)
                first.cancelAndJoin()
                assertFalse(repository.state.value.loading)

                // 总超时短于 30 秒刷新门槛，确认取消后真正开始了第二次网络请求。
                second = launch { repository.load() }
                secondStarted.await()
                assertEquals(2, requests)
                assertTrue(repository.state.value.loading)
            } finally {
                first.cancelAndJoin()
                second?.cancelAndJoin()
            }
        }
    }

    @Test
    fun cancelledTransportCannotOverwriteReplacementState() = runBlocking {
        withTimeout(5_000) {
            val firstResponse = CompletableDeferred<Continuation<List<NpcStarredRepo>>>()
            val secondStarted = CompletableDeferred<Unit>()
            var requests = 0
            val repository = NpcCatalogRepository(starredApi {
                when (++requests) {
                    // 模拟暂时不响应协程取消的 transport，旧请求在新请求启动后才返回。
                    1 -> suspendCoroutine { firstResponse.complete(it) }
                    2 -> {
                        secondStarted.complete(Unit)
                        awaitCancellation()
                    }
                    else -> error("取消恢复不应重复发起 Star 请求")
                }
            })
            val first = launch { repository.load() }
            var second: Job? = null
            var oldResponseReleased = false
            try {
                val continuation = firstResponse.await()
                first.cancel()
                second = launch { repository.load() }
                secondStarted.await()
                assertTrue(repository.state.value.loading)
                val replacementEntries = repository.state.value.entries

                oldResponseReleased = true
                continuation.resume(listOf(NpcStarredRepo(path = "npc/old-transport")))
                first.join()

                assertEquals(2, requests)
                assertTrue(second.isActive)
                assertTrue(repository.state.value.loading)
                assertEquals(replacementEntries, repository.state.value.entries)
                second.cancelAndJoin()
                assertFalse(repository.state.value.loading)
            } finally {
                first.cancel()
                if (!oldResponseReleased && firstResponse.isCompleted) {
                    firstResponse.await().resume(emptyList())
                }
                first.join()
                second?.cancelAndJoin()
            }
        }
    }

    /** 只实现此次测试的挂起 API；不允许意外读取角色配置或其他 CNB 接口。 */
    private fun starredApi(action: suspend () -> List<NpcStarredRepo>): CNBApiService =
        Proxy.newProxyInstance(
            CNBApiService::class.java.classLoader,
            arrayOf(CNBApiService::class.java),
        ) { proxy, method, arguments ->
            when (method.name) {
                "toString" -> "NpcCatalogCancellationApi"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === arguments?.firstOrNull()
                "getStarredNpcRepos" -> {
                    @Suppress("UNCHECKED_CAST")
                    val continuation = arguments!!.last() as Continuation<List<NpcStarredRepo>>
                    action.startCoroutine(continuation)
                    COROUTINE_SUSPENDED
                }
                else -> error("未预期的 CNB API：${method.name}")
            }
        } as CNBApiService
}
