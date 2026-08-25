package club.sshnuke.cnbapp

import android.app.Application
import club.sshnuke.cnbapp.data.local.TokenStore
import club.sshnuke.cnbapp.network.ApiClient
import club.sshnuke.cnbapp.repository.CNBApiRepository
import club.sshnuke.cnbapp.wx.WeChatHelper

/**
 * CNB 应用入口。
 * 负责初始化全局单例（网络层、令牌存储、微信 SDK 等）。
 */
class CNBApplication : Application() {

    lateinit var tokenStore: TokenStore
        private set

    lateinit var apiRepository: CNBApiRepository
        private set

    lateinit var weChatHelper: WeChatHelper
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        tokenStore = TokenStore(this)
        apiRepository = CNBApiRepository(ApiClient.create(tokenStore))
        weChatHelper = WeChatHelper(this)
        WeChatHelper.init(weChatHelper)
    }

    companion object {
        lateinit var instance: CNBApplication
            private set
    }
}
