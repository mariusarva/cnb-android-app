package top.maimaioo.cnbapp.android.ui.viewmodel

internal object AuthErrorMessages {

    fun currentUserHttpError(statusCode: Int, requestId: String?): String {
        val safeRequestId = requestId?.takeIf(REQUEST_ID_PATTERN::matches)
        return buildString {
            append("CNB 用户接口返回 HTTP ")
            append(statusCode)
            append("，请稍后重试。")
            if (safeRequestId != null) {
                append("请求编号：")
                append(safeRequestId)
            }
        }
    }

    private val REQUEST_ID_PATTERN = Regex("[A-Za-z0-9._-]{1,80}")
}
