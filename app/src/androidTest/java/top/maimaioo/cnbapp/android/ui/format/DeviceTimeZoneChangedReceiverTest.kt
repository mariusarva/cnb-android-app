package top.maimaioo.cnbapp.android.ui.format

import android.content.ContextWrapper
import android.content.Intent
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceTimeZoneChangedReceiverTest {
    @Test
    fun publishesTheCurrentTimeZoneWhenSystemBroadcastArrives() {
        val previousTimeZone = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
            var receivedTimeZone: TimeZone? = null
            val receiver = DeviceTimeZoneChangedReceiver { receivedTimeZone = it }

            receiver.onReceive(ContextWrapper(null), Intent(Intent.ACTION_TIMEZONE_CHANGED))

            assertEquals("America/Los_Angeles", receivedTimeZone?.id)
        } finally {
            TimeZone.setDefault(previousTimeZone)
        }
    }

    @Test
    fun ignoresUnrelatedBroadcasts() {
        var receivedTimeZone: TimeZone? = null
        val receiver = DeviceTimeZoneChangedReceiver { receivedTimeZone = it }

        receiver.onReceive(ContextWrapper(null), Intent("test.action.UNRELATED"))

        assertNull(receivedTimeZone)
    }
}
