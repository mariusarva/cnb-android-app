package top.maimaioo.cnbapp.android.utils

/** 创建、关闭预留接口的总开关；写授权正式开放并完成权限接入后再启用。评论权限独立。 */
object CollaborationWriteAvailability {
    const val issuesEnabled = false
    const val pullRequestsEnabled = false
    const val issueReadOnlyMessage = "管理功能即将开放，目前仅支持查看"
    const val pullRequestReadOnlyMessage = "PR 管理功能即将开放，目前仅支持查看"

    fun requireIssueWrite() = check(issuesEnabled) { issueReadOnlyMessage }
    fun requirePullRequestWrite() = check(pullRequestsEnabled) { pullRequestReadOnlyMessage }
}
