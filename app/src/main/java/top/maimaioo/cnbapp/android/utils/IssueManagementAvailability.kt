package top.maimaioo.cnbapp.android.utils

/** Issue 管理写权限获准后统一启用；评论继续使用已有权限，不受此开关影响。 */
object IssueManagementAvailability {
    const val isEnabled = CollaborationWriteAvailability.issuesEnabled
    const val readOnlyMessage = CollaborationWriteAvailability.issueReadOnlyMessage
}
