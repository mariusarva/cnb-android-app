package top.maimaioo.cnbapp.android.ui.navigation

import java.net.URLEncoder

/**
 * 应用内导航路由以及带参数的路由构造器。
 *
 * CNB 仓库路径通常是 "组织/仓库"，因此必须先编码为一个导航参数，
 * 否则其中的斜杠会被 Navigation Compose 当成额外的路径段。
 */
object Routes {
    const val LOGIN = "login"
    const val MAIN = "main"
    const val REPO_DETAIL = "repo/{repoPath}?secret={secret}"
    const val GROUP_REPOS = "group/{groupPath}"
    const val BUILD_DETAIL = "build/{repoPath}/{sn}"
    const val ISSUE_DETAIL = "issue/{repoPath}/{number}"
    const val PR_DETAIL = "pr/{repoPath}/{number}"
    const val CODE_BROWSER = "code/{repoPath}?ref={ref}&path={path}"
    const val UPDATE = "update"

    fun repoDetail(repoPath: String, isSecretRepository: Boolean = false): String =
        "repo/${encode(repoPath)}?secret=$isSecretRepository"

    fun groupRepos(groupPath: String): String = "group/${encode(groupPath)}"

    fun buildDetail(repoPath: String, sn: String): String =
        "build/${encode(repoPath)}/${encode(sn)}"

    fun issueDetail(repoPath: String, number: Int): String =
        "issue/${encode(repoPath)}/$number"

    fun pullRequestDetail(repoPath: String, number: Int): String =
        "pr/${encode(repoPath)}/$number"

    fun codeBrowser(repoPath: String, ref: String? = null, path: String? = null): String {
        val parameters = listOfNotNull(
            ref?.takeIf(String::isNotBlank)?.let { "ref=${encode(it)}" },
            path?.takeIf(String::isNotBlank)?.let { "path=${encode(it)}" },
        )
        return "code/${encode(repoPath)}" + if (parameters.isEmpty()) "" else parameters.joinToString("&", prefix = "?")
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
