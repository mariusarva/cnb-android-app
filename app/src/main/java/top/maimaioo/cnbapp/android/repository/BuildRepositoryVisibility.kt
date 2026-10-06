package top.maimaioo.cnbapp.android.repository

import java.util.Locale

private const val SECRET_REPOSITORY_NORMALIZED_NAME = "apitokenkey"

/**
 * 判断仓库路径是否指向 CNB 的密钥仓库。
 *
 * CNB 当前使用 `api-token-key` 作为密钥仓库名。这里只比较路径最后一个
 * 组件，并忽略大小写和仓库名中的分隔符，兼容下划线、空格等等价写法，
 * 同时避免把同名的组织或父级路径误判为仓库。
 */
fun isSecretRepositoryPath(repoPath: String): Boolean {
    val repositoryName = repoPath.trim()
        .trimEnd('/', '\\')
        .substringAfterLast('/')
        .substringAfterLast('\\')
    val normalizedName = repositoryName
        .filter(Char::isLetterOrDigit)
        .lowercase(Locale.ROOT)
    return normalizedName == SECRET_REPOSITORY_NORMALIZED_NAME
}

/** 返回可展示构建记录的仓库路径，保留原顺序并排除 CNB 密钥仓库。 */
fun visibleBuildRepositoryPaths(repoPaths: Iterable<String>): List<String> =
    repoPaths.filterNot(::isSecretRepositoryPath)
