package top.maimaioo.cnbapp.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import top.maimaioo.cnbapp.android.ui.components.cnbLogoUrl
import top.maimaioo.cnbapp.android.ui.components.cnbUserAvatarUrl
import top.maimaioo.cnbapp.android.ui.components.normalizeCnbImageUrl

class CnbAvatarTest {

    @Test
    fun logoUrlUsesTheCurrentCnbRoute() {
        assertEquals(
            "https://cnb.cool/wuyin.keji/Project/-/logos/s",
            cnbLogoUrl("/wuyin.keji/Project/", size = "s"),
        )
    }

    @Test
    fun userAvatarUrlUsesTheUserAvatarRoute() {
        assertEquals(
            "https://cnb.cool/users/M.M/avatar/l",
            cnbUserAvatarUrl("M.M"),
        )
    }

    @Test
    fun imageUrlNormalizesRelativeAndProtocolRelativeValues() {
        assertEquals("https://cnb.cool/assets/logo.svg", normalizeCnbImageUrl("/assets/logo.svg"))
        assertEquals("https://cdn.example.com/logo.png", normalizeCnbImageUrl("//cdn.example.com/logo.png"))
        assertEquals("https://cdn.example.com/logo.png", normalizeCnbImageUrl("https://cdn.example.com/logo.png"))
    }
}
