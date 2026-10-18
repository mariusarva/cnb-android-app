package top.maimaioo.cnbapp.android.ui.comments

/** Issue/PR 评论共用授权范围；工作模式额外要求仓库开发者资格。 */
fun commentSubmissionPermissionMessage(workMode: Boolean): String =
    "当前账号或授权没有发表评论的权限，请检查仓库权限与 repo-notes:rw 授权（HTTP 403）" +
        if (workMode) "；「NPC 替我上班」需要仓库开发者及以上权限" else ""
