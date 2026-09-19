package top.maimaioo.cnbapp.android

import android.app.Application
import top.maimaioo.cnbapp.android.data.local.TokenStore
import top.maimaioo.cnbapp.android.data.local.EncryptedUpdateGrantStore
import top.maimaioo.cnbapp.android.diagnostics.AppDiagnostics
import top.maimaioo.cnbapp.android.network.ApiClient
import top.maimaioo.cnbapp.android.network.UpdateApiClient
import top.maimaioo.cnbapp.android.repository.CNBApiRepository
import top.maimaioo.cnbapp.android.repository.UpdateRepository

/**
 * CNB 应用入口。
 * 负责初始化全局单例（网络层与加密令牌存储）。
 */
class CNBApplication : Application() {

    lateinit var tokenStore: TokenStore
        private set

    lateinit var apiRepository: CNBApiRepository
        private set

    lateinit var updateRepository: UpdateRepository
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        AppDiagnostics.record(
            "app",
            "启动 ${BuildConfig.APPLICATION_ID} ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}); client_id length=${BuildConfig.CNB_OAUTH_CLIENT_ID.length}, fingerprint=${AppDiagnostics.fingerprint(BuildConfig.CNB_OAUTH_CLIENT_ID)}",
        )
        tokenStore = TokenStore(this)
        apiRepository = CNBApiRepository(ApiClient.create(tokenStore))
        updateRepository = UpdateRepository(
            api = UpdateApiClient.create(),
            grantStore = EncryptedUpdateGrantStore(this),
        )
    }

    companion object {
        lateinit var instance: CNBApplication
            private set
    }
}
