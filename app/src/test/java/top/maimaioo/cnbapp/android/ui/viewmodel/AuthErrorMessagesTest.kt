package top.maimaioo.cnbapp.android.ui.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Test

class AuthErrorMessagesTest {

    @Test
    fun currentUserHttpErrorIncludesStatusAndSafeRequestId() {
        assertEquals(
            "CNB 用户接口返回 HTTP 403，请稍后重试。请求编号：trace-123",
            AuthErrorMessages.currentUserHttpError(403, "trace-123"),
        )
    }

    @Test
    fun currentUserHttpErrorOmitsUnsafeRequestId() {
        assertEquals(
            "CNB 用户接口返回 HTTP 500，请稍后重试。",
            AuthErrorMessages.currentUserHttpError(500, "trace\nsecret"),
        )
    }
}
