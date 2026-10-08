package top.maimaioo.cnbapp.android.repository

import top.maimaioo.cnbapp.android.data.model.Repo

/** 返回可展示构建记录的仓库路径，保留原顺序并排除 CNB 密钥仓库。 */
fun visibleBuildRepositoryPaths(repos: Iterable<Repo>): List<String> =
    repos.filterNot(Repo::isSecretRepository).map(Repo::path)
