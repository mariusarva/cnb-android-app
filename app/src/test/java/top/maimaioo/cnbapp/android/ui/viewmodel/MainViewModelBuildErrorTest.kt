package top.maimaioo.cnbapp.android.ui.viewmodel

import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.serialization.SerializationException
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import top.maimaioo.cnbapp.android.repository.BuildLoadFailure
import top.maimaioo.cnbapp.android.repository.BuildLoadFailureKind
import top.maimaioo.cnbapp.android.repository.RecentBuildsSnapshot

class MainViewModelBuildErrorTest {
    @Test
    fun noRepositoriesOrSuccessfulEmptyResponsesDoNotShowAnError() {
        assertNull(buildLoadErrorMessage(snapshot(total = 0, failures = emptyList())))
        assertNull(buildLoadErrorMessage(snapshot(total = 3, failures = emptyList())))
    }

    @Test
    fun partialAndCompleteFailuresHaveShortSummaries() {
        val failures = (1..6).map { BuildLoadFailure("org/repo-$it", BuildLoadFailureKind.NETWORK) }

        assertEquals(
            "有 6 个仓库的构建记录加载失败",
            buildLoadErrorMessage(snapshot(total = 9, failures = failures)),
        )
        assertEquals(
            "有 6 个仓库的构建记录加载失败",
            buildLoadErrorMessage(snapshot(total = 6, failures = failures)),
        )
    }

    @Test
    fun httpFailuresDistinguishAuthenticationPermissionsTimeoutAndRateLimits() {
        val reasons = mapOf(
            401 to "身份验证失败（HTTP 401）",
            403 to "没有读取构建记录的权限（HTTP 403）",
            404 to "未找到或无权访问（HTTP 404）",
            408 to "请求超时（HTTP 408）",
            429 to "请求过于频繁（HTTP 429）",
            500 to "服务端错误（HTTP 500）",
            503 to "服务端错误（HTTP 503）",
            418 to "请求失败（HTTP 418）",
        )
        reasons.forEach { (status, expected) ->
            assertEquals(expected, buildLoadFailureReason(BuildLoadFailure("org/repo", BuildLoadFailureKind.HTTP, status)))
        }
        assertEquals(
            "HTTP 请求失败",
            buildLoadFailureReason(BuildLoadFailure("org/repo", BuildLoadFailureKind.HTTP)),
        )
    }

    @Test
    fun failuresWithoutHttpStatusKeepTheirDistinctReasons() {
        val reasons = mapOf(
            BuildLoadFailureKind.NETWORK to "网络连接失败，请检查网络",
            BuildLoadFailureKind.TIMEOUT to "请求超时，请稍后重试",
            BuildLoadFailureKind.RESPONSE to "响应数据无法识别",
            BuildLoadFailureKind.UNKNOWN to "加载失败，请重试",
        )
        reasons.forEach { (kind, expected) ->
            assertEquals(expected, buildLoadFailureReason(BuildLoadFailure("org/repo", kind)))
        }
    }

    @Test
    fun repositoryListHttpFailureShowsSafeCauseWithoutTheResponseBody() {
        val sensitiveBody = "example credential and private response data"
        val error = HttpException(Response.error<Any>(401, sensitiveBody.toResponseBody()))

        val message = buildLoadRequestErrorMessage(error)

        assertEquals("构建记录加载失败：身份验证失败（HTTP 401）", message)
        assertFalse(message.contains(sensitiveBody))
        assertFalse(message.contains("退出"))
        assertFalse(message.contains("登录已失效"))
    }

    @Test
    fun repositoryListFailuresDoNotExposeExceptionMessages() {
        val sensitiveMessage = "example credential and request parameters"
        val errors = listOf(
            IOException(sensitiveMessage) to "网络连接失败，请检查网络",
            SocketTimeoutException(sensitiveMessage) to "请求超时，请稍后重试",
            SerializationException(sensitiveMessage) to "响应数据无法识别",
            IllegalStateException(sensitiveMessage) to "加载失败，请重试",
        )

        errors.forEach { (error, reason) ->
            val message = buildLoadRequestErrorMessage(error)
            assertEquals("构建记录加载失败：$reason", message)
            assertFalse(message.contains(sensitiveMessage))
        }
    }

    private fun snapshot(total: Int, failures: List<BuildLoadFailure>) = RecentBuildsSnapshot(
        builds = emptyList(),
        completedRepos = total,
        totalRepos = total,
        failedRepositories = failures,
    )
}
