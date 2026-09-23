package top.maimaioo.cnbapp.android.repository

import org.junit.Assert.assertEquals
import org.junit.Test

class Base64ContentTest {

    @Test
    fun decodesUtf8ContentWithWhitespace() {
        assertEquals("你好\nCNB", decodeBase64Utf8("5L2g5aW9\nCkNOQg=="))
    }
}
