package top.maimaioo.cnbapp.android

import android.app.Application
import top.maimaioo.cnbapp.android.data.local.TokenStore
import top.maimaioo.cnbapp.android.network.ApiClient
import top.maimaioo.cnbapp.android.repository.CNBApiRepository

/**
 * CNB 应用入口。
 * 负责初始化全局单例（网络层与加密令牌存储）。
 */
class CNBApplication : Application() {

    lateinit var tokenStore: TokenStore
        private set

    lateinit var apiRepository: CNBApiRepository
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        tokenStore = TokenStore(this)
        apiRepository = CNBApiRepository(ApiClient.create(tokenStore))
    }

    companion object {
        lateinit var instance: CNBApplication
            private set
    }
}
