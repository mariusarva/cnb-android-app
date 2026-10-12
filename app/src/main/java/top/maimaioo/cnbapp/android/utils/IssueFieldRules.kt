package top.maimaioo.cnbapp.android.utils

/** CNB Issue 管理接口的公共字段约束，供输入界面和请求校验复用。 */
const val MAX_ISSUE_ASSIGNEES = 8
const val MAX_ISSUE_LABELS = 10
val ISSUE_PRIORITIES = listOf("-2P", "-1P", "P0", "P1", "P2", "P3")

fun isValidIssueStateChange(state: String, reason: String?): Boolean = when (state) {
    "open" -> reason == "reopened"
    "closed" -> reason == "completed" || reason == "not_planned"
    else -> false
}
