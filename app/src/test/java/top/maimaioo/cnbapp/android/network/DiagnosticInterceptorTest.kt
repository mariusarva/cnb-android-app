package top.maimaioo.cnbapp.android.network

import okhttp3.OkHttpClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics

class DiagnosticInterceptorTest {
    @Test
    fun imageDiagnosticsDistinguishHtmlResponsesWithoutLoggingUrlsOrCredentials() {
        AppDiagnostics.clear()
        val client = OkHttpClient.Builder().addInterceptor(DiagnosticInterceptor("content-image"))
            .addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").header("Content-Type", "text/html; charset=utf-8")
                    .body("<html>fixture-secret</html>".toResponseBody("text/html".toMediaType())).build()
            }.build()
        client.newCall(Request.Builder().url("https://api.cnb.cool/private/repo/-/imgs/issues/private.png?signature=fixture-secret")
            .header("Authorization", "Bearer fixture-secret").build()).execute().close()
        val message = AppDiagnostics.entries.value.last().message
        assertTrue(message.contains("content_type=text/html"))
        assertFalse(message.contains("private"))
        assertFalse(message.contains("fixture-secret"))
        AppDiagnostics.clear()
    }

    @Test
    fun rateLimitLogsOnlyNormalizedRetryTimeAndSafeRequestIdentifier() {
        val message = limitedResponse("600")
        assertTrue(message.contains("retry_after_ms=600000"))
        assertTrue(message.contains("request_id=fixture-request"))
        assertFalse(message.contains("fixture-secret"))
    }

    @Test
    fun malformedRetryAfterIsNotCopiedIntoDiagnostics() {
        val message = limitedResponse("fixture-secret")
        assertTrue(message.contains("retry_after_ms=unspecified"))
        assertFalse(message.contains("fixture-secret"))
    }

    private fun limitedResponse(retryAfter: String): String {
        AppDiagnostics.clear()
        val client = OkHttpClient.Builder().addInterceptor(DiagnosticInterceptor("cnb-api"))
            .addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(429).message("Too Many Requests").header("Retry-After", retryAfter)
                    .header("X-Request-ID", "fixture-request").header("Set-Cookie", "fixture-secret")
                    .body("fixture-secret".toResponseBody()).build()
            }.build()
        client.newCall(Request.Builder().url("https://api.example/org/repo/-/pulls?authors=fixture-secret")
            .header("Authorization", "Bearer fixture-secret").build()).execute().close()
        return AppDiagnostics.entries.value.last().message.also { AppDiagnostics.clear() }
    }
}
