package top.maimaioo.cnbapp.android.wxapi

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.tencent.mm.opensdk.constants.ConstantsAPI
import com.tencent.mm.opensdk.modelbase.BaseReq
import com.tencent.mm.opensdk.modelbase.BaseResp
import com.tencent.mm.opensdk.modelmsg.SendAuth
import com.tencent.mm.opensdk.openapi.IWXAPIEventHandler
import top.maimaioo.cnbapp.android.CNBApplication
import top.maimaioo.cnbapp.android.wx.WeChatHelper

/**
 * 微信 SDK 回调 Activity。
 * 微信拉起本 Activity 以回传登录结果，需放置在 wxapi 包下且类名固定为 WXEntryActivity。
 */
class WXEntryActivity : Activity(), IWXAPIEventHandler {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WeChatHelper.instance.handleIntent(intent, this)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        WeChatHelper.instance.handleIntent(intent, this)
    }

    override fun onReq(req: BaseReq?) {
        // 微信发来的请求（通常不需要处理）
    }

    override fun onResp(resp: BaseResp?) {
        when (resp?.errCode) {
            BaseResp.ErrCode.ERR_OK -> {
                // 登录成功，拿 code
                if (resp is SendAuth.Resp) {
                    val code = resp.code
                    WeChatHelper.onAuthResult(code)
                }
            }
            BaseResp.ErrCode.ERR_USER_CANCEL -> {
                Toast.makeText(this, "用户取消微信登录", Toast.LENGTH_SHORT).show()
                WeChatHelper.onAuthResult(null)
            }
            else -> {
                Toast.makeText(this, "微信登录失败: ${resp?.errStr ?: "未知错误"}", Toast.LENGTH_SHORT).show()
                WeChatHelper.onAuthResult(null)
            }
        }
        finish()
    }
}
