package top.maimaioo.cnbapp.android.ui.format

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import java.util.TimeZone

@Composable
fun rememberDeviceTimeZone(): TimeZone {
    val context = LocalContext.current.applicationContext
    var timeZoneId by remember { mutableStateOf(TimeZone.getDefault().id) }

    DisposableEffect(context) {
        val receiver = DeviceTimeZoneChangedReceiver { timeZoneId = it.id }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(Intent.ACTION_TIMEZONE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { context.unregisterReceiver(receiver) }
    }

    return remember(timeZoneId) { TimeZone.getTimeZone(timeZoneId) }
}

internal class DeviceTimeZoneChangedReceiver(
    private val onTimeZoneChanged: (TimeZone) -> Unit,
) : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_TIMEZONE_CHANGED) {
            onTimeZoneChanged(TimeZone.getDefault())
        }
    }
}
