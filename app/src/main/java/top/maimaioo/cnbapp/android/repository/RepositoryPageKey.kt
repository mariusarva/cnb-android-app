package top.maimaioo.cnbapp.android.repository

/** 仓库详情分页按路径、页码、大小及分支或状态隔离；各接口使用独立缓存。 */
internal data class RepositoryPageKey(
    val repoPath: String,
    val page: Int,
    val pageSize: Int,
    val filter: String? = null,
)
