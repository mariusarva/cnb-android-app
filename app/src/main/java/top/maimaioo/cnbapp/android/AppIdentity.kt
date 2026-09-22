package top.maimaioo.cnbapp.android

/** 构建期注入的 AuthService/update-service 应用标识；它是公开路由元数据，不是 secret。 */
object AppIdentity {
    val cnbAppId: String
        get() = BuildConfig.CNB_APP_ID
}
