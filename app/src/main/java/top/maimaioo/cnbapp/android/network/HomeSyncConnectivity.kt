package top.maimaioo.cnbapp.android.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper

/** 仅由前台账号导航订阅；联网恢复立即唤醒同一个账号调度器。 */
class HomeSyncConnectivity(context: Context, private val changed: (Boolean) -> Unit) : AutoCloseable {
    private val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var closed = false
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = report()
        override fun onLost(network: Network) = report()
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = report()
    }
    init { manager.registerDefaultNetworkCallback(callback); report() }
    private fun report() {
        val online = manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        handler.post { if (!closed) changed(online) }
    }
    override fun close() { closed = true; manager.unregisterNetworkCallback(callback); handler.removeCallbacksAndMessages(null) }
}
