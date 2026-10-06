package top.maimaioo.cnbapp.android.ui.viewmodel

import retrofit2.HttpException
import top.maimaioo.cnbapp.android.repository.BuildLoadFailure
import top.maimaioo.cnbapp.android.repository.BuildLoadFailureKind
import top.maimaioo.cnbapp.android.repository.RecentBuildsSnapshot
import top.maimaioo.cnbapp.android.repository.toBuildLoadFailureKind

/** 概览只展示失败数量，具体仓库及安全原因由界面展开呈现。 */
internal fun buildLoadErrorMessage(snapshot: RecentBuildsSnapshot): String? =
    if (snapshot.failedRepos == 0) null else "有 ${snapshot.failedRepos} 个仓库的构建记录加载失败"

/** 不使用异常消息或响应正文，避免诊断提示包含凭证、请求参数或服务端原始数据。 */
internal fun buildLoadFailureReason(failure: BuildLoadFailure): String = when (failure.kind) {
    BuildLoadFailureKind.HTTP -> when (failure.statusCode) {
        401 -> "身份验证失败（HTTP 401）"
        403 -> "没有读取构建记录的权限（HTTP 403）"
        404 -> "未找到或无权访问（HTTP 404）"
        408 -> "请求超时（HTTP 408）"
        429 -> "请求过于频繁（HTTP 429）"
        in 500..599 -> "服务端错误（HTTP ${failure.statusCode}）"
        null -> "HTTP 请求失败"
        else -> "请求失败（HTTP ${failure.statusCode}）"
    }
    BuildLoadFailureKind.NETWORK -> "网络连接失败，请检查网络"
    BuildLoadFailureKind.TIMEOUT -> "请求超时，请稍后重试"
    BuildLoadFailureKind.RESPONSE -> "响应数据无法识别"
    BuildLoadFailureKind.UNKNOWN -> "加载失败，请重试"
}

/** 仓库列表尚未取得时也保留明确的失败类别，便于区分网络与权限问题。 */
internal fun buildLoadRequestErrorMessage(error: Exception): String {
    val failure = BuildLoadFailure(
        repoPath = "",
        kind = error.toBuildLoadFailureKind(),
        statusCode = (error as? HttpException)?.code(),
    )
    return "构建记录加载失败：${buildLoadFailureReason(failure)}"
}
