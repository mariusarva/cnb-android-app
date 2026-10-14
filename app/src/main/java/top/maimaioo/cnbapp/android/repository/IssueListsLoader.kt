package top.maimaioo.cnbapp.android.repository

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import top.maimaioo.cnbapp.android.data.model.Issue

data class IssueLists(
    val assignedOpen: List<Issue> = emptyList(),
    val assignedClosed: List<Issue> = emptyList(),
    val createdOpen: List<Issue> = emptyList(),
    val createdClosed: List<Issue> = emptyList(),
)

/** 先发布两类开启 Issue，关闭请求随后执行；关闭失败不会丢失已取得的开启结果。 */
class IssueListsLoader(
    private val fetchAssigned: suspend (state: String) -> List<Issue>,
    private val fetchCreated: suspend (state: String) -> List<Issue>,
) {
    fun load(previous: IssueLists = IssueLists()): Flow<IssueLists> = flow {
        val open = coroutineScope {
            val assigned = async { fetchAssigned("open") }
            val created = async { fetchCreated("open") }
            previous.copy(assignedOpen = assigned.await(), createdOpen = created.await())
        }
        emit(open)
        val closed = coroutineScope {
            val assigned = async { fetchAssigned("closed") }
            val created = async { fetchCreated("closed") }
            open.copy(assignedClosed = assigned.await(), createdClosed = created.await())
        }
        emit(closed)
    }
}
