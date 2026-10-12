package top.maimaioo.cnbapp.android.data.model

import top.maimaioo.cnbapp.android.network.ChangedFile

/** 概览接口不提供改动统计；仅从成功读完的文件和提交响应计算，null 表示尚未取得。 */
data class PullRequestStatistics(
    val additions: Long? = null,
    val deletions: Long? = null,
    val changedFiles: Int? = null,
    val commits: Int? = null,
) {
    fun withFiles(files: List<ChangedFile>?): PullRequestStatistics = copy(
        additions = files?.takeIf { it.all { file -> file.additions != null } }
            ?.sumOf { checkNotNull(it.additions).toLong() },
        deletions = files?.takeIf { it.all { file -> file.deletions != null } }
            ?.sumOf { checkNotNull(it.deletions).toLong() },
        changedFiles = files?.size,
    )

    fun withCommits(commits: List<Commit>?): PullRequestStatistics = copy(commits = commits?.size)
}
