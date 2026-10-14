package top.maimaioo.cnbapp.android.utils

/** Issue 管理写权限获准后统一启用；评论继续使用已有权限，不受此开关影响。 */
object IssueManagementAvailability {
    const val isEnabled = false
    const val readOnlyMessage = "管理功能即将开放，目前仅支持查看"
}
