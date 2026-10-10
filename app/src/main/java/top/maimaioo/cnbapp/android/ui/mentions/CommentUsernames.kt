package top.maimaioo.cnbapp.android.ui.mentions

/**
 * 判断用户名是否可以安全地拼接到 CNB 评论的 @ 提及正文中。
 *
 * 用户名的服务端字符集没有在公开接口中声明，因此这里只排除会改变提及语法
 * 或 URL 路径含义的字符，不限制语言或字母表。
 */
fun isValidCommentUsername(username: String): Boolean {
    if (username.isEmpty() || username.length > 256) return false
    return username.none { character ->
        character.isWhitespace() || character.isISOControl() || character in "/\\@()?#%"
    }
}
