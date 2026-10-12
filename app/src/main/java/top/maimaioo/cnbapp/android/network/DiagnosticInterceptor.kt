package top.maimaioo.cnbapp.android.network

import okhttp3.Interceptor
import okhttp3.Response
import top.maimaioo.cnbapp.android.BuildConfig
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
        val endpoint = if (
            BuildConfig.CNB_ALPHA_API_DIAGNOSTICS && category == "cnb-api"
        ) {
            request.url.encodedPath
                .substringAfter("/-/", missingDelimiterValue = "")
                .takeIf(String::isNotBlank)
                ?.let { "-/$it" }
                ?: "cnb-api"
        } else {
            "${request.url.host}${request.url.encodedPath}"
        }
        val startedAt = System.nanoTime()
        AppDiagnostics.record(
            category,
            "${request.method} $endpoint",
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
            AppDiagnostics.record(
                category,
                "HTTP ${response.code} (${elapsed}ms) $endpoint$requestIdSuffix$retryAfterSuffix",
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
            AppDiagnostics.record(
                category,
                "网络异常 ${error::class.java.simpleName} (${elapsed}ms) $endpoint",
                DiagnosticLevel.ERROR,
            )
            throw error
        }
    }

}
