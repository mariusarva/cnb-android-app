package top.maimaioo.cnbapp.android.ui.format

import top.maimaioo.cnbapp.android.data.model.Repo
import top.maimaioo.cnbapp.android.utils.parseCnbTimestamp

enum class RepositoryVisibility(val label: String) {
    ALL("全部"), PUBLIC("公开"), PRIVATE("私有"), SECRET("密钥"),
}

enum class RepositorySort(val label: String) {
    RECENT("最近更新"), NAME("仓库名称"), STARS("Star 数量"),
}

fun Repo.visibilityLabel(): String? = when ((visibilityLevel ?: visibility)?.lowercase()) {
    "public" -> "公开"
    "private" -> "私有"
    "secret" -> "密钥"
    else -> null
}

/** 列表筛选仅处理当前账号可见的仓库，不产生搜索请求；同名仓库按完整路径区分。 */
fun filterRepositories(
    repos: List<Repo>,
    query: String,
    visibility: RepositoryVisibility,
    sort: RepositorySort,
): List<Repo> {
    val keyword = query.trim()
    val filtered = repos.distinctBy { it.path }.filter { repo ->
        (visibility == RepositoryVisibility.ALL ||
            (repo.visibilityLevel ?: repo.visibility).equals(visibility.name, ignoreCase = true)) &&
            (keyword.isEmpty() || listOf(repo.name, repo.path, repo.description.orEmpty())
                .any { it.contains(keyword, ignoreCase = true) })
    }
    val byName = Comparator<Repo> { left, right -> left.path.compareTo(right.path, ignoreCase = true) }
    return when (sort) {
        RepositorySort.NAME -> filtered.sortedWith(byName)
        RepositorySort.STARS -> filtered.sortedWith(compareByDescending<Repo> { it.star_count }.then(byName))
        RepositorySort.RECENT -> filtered.sortedWith(compareByDescending<Repo> {
            parseCnbTimestamp(it.last_activity ?: it.updated_at ?: it.created_at)?.time ?: Long.MIN_VALUE
        }.then(byName))
    }
}
