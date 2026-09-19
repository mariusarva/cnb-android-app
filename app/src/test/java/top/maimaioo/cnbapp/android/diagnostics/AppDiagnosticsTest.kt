package top.maimaioo.cnbapp.android.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppDiagnosticsTest {

    @Test
    fun sanitizeRedactsCredentialFields() {
        val result = AppDiagnostics.sanitize(
            "client_secret=secret access_token=access refresh_token=refresh device_code=device " +
                "{\"access_token\":\"json-access\",\"client_secret\":\"json-secret\"}",
        )

        assertFalse(result.contains("client_secret=secret"))
        assertFalse(result.contains("access_token=access"))
        assertFalse(result.contains("refresh_token=refresh"))
        assertFalse(result.contains("device_code=device"))
        assertFalse(result.contains("json-access"))
        assertFalse(result.contains("json-secret"))
        assertTrue(result.contains("<redacted>"))
    }

    @Test
    fun fingerprintIsStableAndShort() {
        val first = AppDiagnostics.fingerprint("cnb-app-mm")
        assertEquals(first, AppDiagnostics.fingerprint("cnb-app-mm"))
        assertEquals(12, first.length)
        assertFalse(first.contains("cnb-app-mm"))
    }

    @Test
    fun recordDoesNotFailWhenAndroidLogIsUnavailableInJvmTests() {
        AppDiagnostics.clear()

        AppDiagnostics.record("test", "diagnostic event")

        assertEquals("diagnostic event", AppDiagnostics.entries.value.single().message)
        AppDiagnostics.clear()
    }
}
