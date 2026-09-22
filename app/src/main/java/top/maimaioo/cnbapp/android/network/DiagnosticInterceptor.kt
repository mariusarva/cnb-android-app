package top.maimaioo.cnbapp.android.network

import okhttp3.Interceptor
import okhttp3.Response
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.diagnostics.DiagnosticLevel

/** 只记录请求摘要，不记录 query、headers 或 body。 */
class DiagnosticInterceptor(
    private val category: String,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val endpoint = "${request.url.host}${request.url.encodedPath}"
        val startedAt = System.nanoTime()
        AppDiagnostics.record(category, "${request.method} $endpoint")
        return try {
            val response = chain.proceed(request)
            val elapsed = (System.nanoTime() - startedAt) / 1_000_000L
            val requestId = response.header("X-Request-ID")
                ?: response.header("X-Trace-ID")
            val requestIdSuffix = requestId?.takeIf(String::isNotBlank)?.let { " request_id=$it" }.orEmpty()
            AppDiagnostics.record(category, "HTTP ${response.code} (${elapsed}ms) $endpoint$requestIdSuffix")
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
