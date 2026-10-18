package top.maimaioo.cnbapp.android.network

import okhttp3.Interceptor
import okhttp3.Response
import retrofit2.Invocation
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import java.util.concurrent.atomic.AtomicLong
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticResult
import top.maimaioo.cnbapp.android.diagnostics.toSafeDiagnosticIdentifier
import top.maimaioo.cnbapp.android.utils.parseRetryAfterMillis

/** 只记录请求摘要，不记录 query、headers 或 body。 */
class DiagnosticInterceptor(
    private val category: String,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        // Retrofit 方法名不包含仓库、用户、文件、授权事务等动态路径值。
        val endpoint = request.tag(Invocation::class.java)?.method()?.name
            ?: request.url.encodedPath.substringAfter("/-/", "").substringBefore('/').takeIf { it == "pulls" || it == "issues" }
            ?: when {
                request.url.encodedPath.endsWith("/poll") -> "device-poll"
                request.url.encodedPath.endsWith("/refresh") -> "token-refresh"
                request.url.encodedPath.endsWith("/revoke") -> "token-revoke"
                request.url.encodedPath.endsWith("/device-authorizations") -> "device-authorization"
                request.url.encodedPath.endsWith("/device/auth") -> "device-authorization"
                request.url.encodedPath.endsWith("/token") -> "token-exchange"
                else -> category
            }
        val callId = requestSequence.incrementAndGet()
        val resource = if (category == "cnb-api") " resource_ref=${AppDiagnostics.fingerprint(request.url.encodedPath.substringBefore("/-/"))}" else ""
        val summary = "call_id=$callId method=${request.method} endpoint=$endpoint$resource"
        val startedAt = System.nanoTime()
        AppDiagnostics.record(
            category,
            summary,
            result = DiagnosticResult.START,
        )
        return try {
            val response = chain.proceed(request)
            val elapsed = (System.nanoTime() - startedAt) / 1_000_000L
            val requestId = response.header("X-Request-ID")
                ?: response.header("X-Trace-ID")
            val requestIdSuffix = requestId.toSafeDiagnosticIdentifier()
                ?.let { " request_id=$it" }
                .orEmpty()
            val failed = response.code >= 400
            val retryAfterSuffix = if (response.code == 429) {
                parseRetryAfterMillis(response.header("Retry-After"))?.let { " retry_after_ms=$it" }
                    ?: " retry_after_ms=unspecified"
            } else ""
            val imageTypeSuffix = if (category == "content-image") {
                val type = response.body?.contentType()
                " content_type=${type?.let { "${it.type}/${it.subtype}" } ?: "none"}"
            } else ""
            AppDiagnostics.record(
                category,
                "HTTP ${response.code} (${elapsed}ms) $summary$requestIdSuffix$retryAfterSuffix$imageTypeSuffix redirects=${redirectCount(response)}",
                level = when {
                    response.code >= 500 -> DiagnosticLevel.ERROR
                    failed -> DiagnosticLevel.WARN
                    else -> DiagnosticLevel.INFO
                },
                result = if (failed) DiagnosticResult.FAILURE else DiagnosticResult.SUCCESS,
            )
            response
        } catch (error: Exception) {
            val elapsed = (System.nanoTime() - startedAt) / 1_000_000L
            val cancelled = chain.call().isCanceled()
            val reason = when {
                cancelled -> "cancelled"
                error is UnknownHostException -> "dns"
                error is SocketTimeoutException -> "timeout"
                error is SSLException -> "tls"
                error is ConnectException -> "connection"
                else -> "io"
            }
            AppDiagnostics.record(
                category,
                "网络异常 ${error::class.java.simpleName} (${elapsed}ms) $summary reason=$reason",
                if (cancelled) DiagnosticLevel.INFO else DiagnosticLevel.ERROR,
                result = if (cancelled) DiagnosticResult.CANCELLED else DiagnosticResult.FAILURE,
                error = error.takeUnless { cancelled },
            )
            throw error
        }
    }

    private fun redirectCount(response: Response): Int =
        generateSequence(response.priorResponse) { it.priorResponse }.count()

    companion object {
        private val requestSequence = AtomicLong()
    }
}
