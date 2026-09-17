package top.maimaioo.cnbapp.android.wx

import android.content.Context
import android.content.Intent
import top.maimaioo.cnbapp.android.BuildConfig
import com.tencent.mm.opensdk.modelmsg.SendAuth
import com.tencent.mm.opensdk.openapi.IWXAPI
import com.tencent.mm.opensdk.openapi.IWXAPIEventHandler
import com.tencent.mm.opensdk.openapi.WXAPIFactory

/**
 * 微信 SDK 助手：负责注册微信 AppId、发起登录授权、接收回调 code。
 */
class WeChatHelper(context: Context) {

    val api: IWXAPI = WXAPIFactory.createWXAPI(context, BuildConfig.WECHAT_APP_ID, true).apply {
        registerApp(BuildConfig.WECHAT_APP_ID)
    }

    /** 是否已安装微信 */
    fun isWeChatInstalled(): Boolean = api.isWXAppInstalled

    /** 发起微信授权登录（拉取用户 openid/unionid 等） */
    fun sendAuthRequest(scope: String = "snsapi_userinfo", state: String = "cnb_login"): Boolean {
        if (!isWeChatInstalled()) return false
        val req = SendAuth.Req().apply {
            this.scope = scope
            this.state = state
        }
        return api.sendReq(req)
    }

    fun handleIntent(intent: Intent?, callback: IWXAPIEventHandler) {
        api.handleIntent(intent, callback)
    }

    companion object {
        lateinit var instance: WeChatHelper
            private set

        fun init(helper: WeChatHelper) {
            instance = helper
        }

        /** 登录结果回调（由 WXEntryActivity 调用） */
        var onAuthResult: (code: String?) -> Unit = {}
    }
}
