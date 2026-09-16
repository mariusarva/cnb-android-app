package top.maimaioo.cnbapp.android.repository

import top.maimaioo.cnbapp.android.data.model.*
import top.maimaioo.cnbapp.android.network.CNBApiService
import top.maimaioo.cnbapp.android.network.ChangedFile
import top.maimaioo.cnbapp.android.network.CreateCommentRequest
import top.maimaioo.cnbapp.android.network.CreateIssueRequest
import top.maimaioo.cnbapp.android.network.StartBuildRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * CNB 数据仓库：对 API 服务做轻量封装，统一 IO 线程调度。
 */
class CNBApiRepository(private val api: CNBApiService) {

    suspend fun getCurrentUser(): User = withContext(Dispatchers.IO) { api.getCurrentUser() }

    suspend fun getMyGroups(): List<Group> = withContext(Dispatchers.IO) { api.getMyGroups() }

    suspend fun getMyRepos(): List<Repo> = withContext(Dispatchers.IO) { api.getMyRepos() }

    suspend fun getMyIssues(state: String? = null): List<Issue> =
        withContext(Dispatchers.IO) { api.getMyIssues(state = state) }

    suspend fun getMyStaredRepos(): List<Repo> =
        withContext(Dispatchers.IO) { api.getMyStaredRepos() }

    suspend fun getGroupRepos(slug: String): List<Repo> =
        withContext(Dispatchers.IO) { api.getGroupRepos(slug) }

    suspend fun getSubGroups(slug: String): List<Group> =
        withContext(Dispatchers.IO) { api.getSubGroups(slug) }

    suspend fun getRepo(repoPath: String): Repo =
        withContext(Dispatchers.IO) { api.getRepo(repoPath) }

    suspend fun getBranches(repoPath: String): List<Branch> =
        withContext(Dispatchers.IO) { api.getBranches(repoPath) }

    suspend fun getTags(repoPath: String): List<Tag> =
        withContext(Dispatchers.IO) { api.getTags(repoPath) }

    suspend fun getCommits(repoPath: String, ref: String? = null): List<Commit> =
        withContext(Dispatchers.IO) { api.getCommits(repoPath, ref = ref) }

    suspend fun getContents(repoPath: String, ref: String? = null, path: String? = null): List<ContentItem> =
        withContext(Dispatchers.IO) { api.getContents(repoPath, ref = ref, path = path) }

    suspend fun getRawFile(repoPath: String, refWithPath: String): String =
        withContext(Dispatchers.IO) { api.getRawFile(repoPath, refWithPath) }

    suspend fun getIssues(repoPath: String, state: String? = null): List<Issue> =
        withContext(Dispatchers.IO) { api.getIssues(repoPath, state = state) }

    suspend fun getIssue(repoPath: String, number: Int): Issue =
        withContext(Dispatchers.IO) { api.getIssue(repoPath, number) }

    suspend fun createIssue(repoPath: String, title: String, description: String?): Issue =
        withContext(Dispatchers.IO) {
            api.createIssue(repoPath, CreateIssueRequest(title = title, description = description))
        }

    suspend fun getIssueComments(repoPath: String, number: Int): List<Note> =
        withContext(Dispatchers.IO) { api.getIssueComments(repoPath, number) }

    suspend fun createIssueComment(repoPath: String, number: Int, body: String): Note =
        withContext(Dispatchers.IO) {
            api.createIssueComment(repoPath, number, CreateCommentRequest(body))
        }

    suspend fun getLabels(repoPath: String): List<Label> =
        withContext(Dispatchers.IO) { api.getLabels(repoPath) }

    suspend fun getPulls(repoPath: String, state: String? = null): List<PullRequest> =
        withContext(Dispatchers.IO) { api.getPulls(repoPath, state = state) }

    suspend fun getPull(repoPath: String, number: Int): PullRequest =
        withContext(Dispatchers.IO) { api.getPull(repoPath, number) }

    suspend fun getPullFiles(repoPath: String, number: Int): List<ChangedFile> =
        withContext(Dispatchers.IO) { api.getPullFiles(repoPath, number) }

    suspend fun getPullCommits(repoPath: String, number: Int): List<Commit> =
        withContext(Dispatchers.IO) { api.getPullCommits(repoPath, number) }

    suspend fun getBuildLogs(repoPath: String): List<Build> =
        withContext(Dispatchers.IO) { api.getBuildLogs(repoPath) }

    suspend fun getBuildStatus(repoPath: String, sn: String): Build =
        withContext(Dispatchers.IO) { api.getBuildStatus(repoPath, sn) }

    suspend fun startBuild(repoPath: String, branch: String? = null): Build =
        withContext(Dispatchers.IO) {
            api.startBuild(repoPath, StartBuildRequest(branch = branch))
        }

    suspend fun getPackages(slug: String): List<Package> =
        withContext(Dispatchers.IO) { api.getPackages(slug) }

    suspend fun searchRepos(query: String): List<Repo> =
        withContext(Dispatchers.IO) { api.searchRepos(query) }
}
