package top.maimaioo.cnbapp.android.diagnostics

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** 只记录生命周期、网络能力和进程退出分类，不读取 SSID、IP、Intent 参数或系统日志。 */
internal object RuntimeDiagnostics {
    fun install(app: Application) {
        if (!AppDiagnostics.enabled) return
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            private fun event(activity: Activity, state: String) = AppDiagnostics.record(
                "lifecycle", "activity=${activity.javaClass.simpleName} state=$state",
            )
            override fun onActivityCreated(activity: Activity, state: Bundle?) = event(activity, "created")
            override fun onActivityStarted(activity: Activity) = event(activity, "started")
            override fun onActivityResumed(activity: Activity) = event(activity, "resumed")
            override fun onActivityPaused(activity: Activity) = event(activity, "paused")
            override fun onActivityStopped(activity: Activity) = event(activity, "stopped")
            override fun onActivityDestroyed(activity: Activity) = event(activity, "destroyed")
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        })
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        runCatching {
            connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = AppDiagnostics.record("network", "state=available")
                override fun onLost(network: Network) = AppDiagnostics.record("network", "state=lost")
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    val transports = buildList {
                        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("wifi")
                        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("cellular")
                        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("ethernet")
                        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add("vpn")
                    }.joinToString(",").ifEmpty { "other" }
                    AppDiagnostics.record("network", "transport=$transports validated=${capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)}")
                }
            })
            if (connectivity.activeNetwork == null) AppDiagnostics.record("network", "state=offline")
        }.onFailure { AppDiagnostics.record("network", "网络状态监听不可用", DiagnosticLevel.WARN, error = it) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                runCatching {
                    app.getSystemService(ActivityManager::class.java)
                        .getHistoricalProcessExitReasons(app.packageName, 0, 5).forEach { exit ->
                            AppDiagnostics.record("process-exit", "previous_exit_at=${exit.timestamp} reason=${exit.reason} status=${exit.status} importance=${exit.importance}")
                        }
                }.onFailure { AppDiagnostics.record("process-exit", "退出记录读取不可用", DiagnosticLevel.WARN, error = it) }
            }
        }
    }
}
