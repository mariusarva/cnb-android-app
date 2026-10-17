package top.maimaioo.cnbapp.android.data.local

import kotlinx.serialization.Serializable
import top.maimaioo.cnbapp.android.data.model.HomeMutation
import top.maimaioo.cnbapp.android.data.model.HomeOperation
import top.maimaioo.cnbapp.android.data.model.HomeRemoteState
import top.maimaioo.cnbapp.android.data.model.Repo

/** 本机意图与冻结批次也进入同一加密存储，进程退出后原样重试。 */
@Serializable
data class HomeLocalChange(
    val id: String,
    val operation: HomeOperation,
    val afterUnpin: String? = null,
    val imported: Boolean = false,
)

@Serializable
data class FrozenHomeMutation(val request: HomeMutation, val changeIds: List<String>)

@Serializable
data class HomeSyncAccount(
    val confirmed: HomeRemoteState? = null,
    val migrated: Boolean = false,
    val originalProjects: List<Repo> = emptyList(),
    val originalLayout: HomeLayout = HomeLayout.CARDS,
    val pending: List<HomeLocalChange> = emptyList(),
    val inFlight: FrozenHomeMutation? = null,
    val lastSuccessMillis: Long? = null,
)

internal fun HomeLayout.wireName() = if (this == HomeLayout.CARDS) "cards" else "compact"
internal fun String.homeLayout() = if (this == "compact") HomeLayout.COMPACT else HomeLayout.CARDS

/** 只合并尚未发送的意图；先解除再新增，避免分批时暂时超过项目上限。 */
internal fun compactHomeChanges(pending: List<HomeLocalChange>): List<HomeLocalChange> {
    val pathChanges = linkedMapOf<String, HomeLocalChange>()
    var reorder: HomeLocalChange? = null
    var layout: HomeLocalChange? = null
    for (change in pending) {
        when (change.operation.type) {
            "pin", "unpin" -> {
                val path = requireNotNull(change.operation.path)
                val dependencyWasUnsent = change.afterUnpin != null && pending.any { it.id == change.afterUnpin }
                pathChanges.remove(path)
                pathChanges[path] = if (dependencyWasUnsent) change.copy(afterUnpin = null) else change
            }
            "reorder" -> reorder = change
            "set_layout" -> layout = change
        }
    }
    return pathChanges.values.filter { it.operation.type == "unpin" } +
        pathChanges.values.filter { it.operation.type == "pin" } + listOfNotNull(reorder, layout)
}

/** 排序只移动仍存在的路径；解除不能被旧排序恢复。 */
internal fun projectHomeState(remote: HomeRemoteState, pending: List<HomeLocalChange>): Pair<List<String>, HomeLayout> {
    val paths = remote.pinnedPaths.toMutableList()
    var layout = remote.layout.homeLayout()
    pending.forEach { change ->
        val operation = change.operation
        when (operation.type) {
            "pin" -> if (operation.path !in paths) paths.add(requireNotNull(operation.path))
            "unpin" -> paths.remove(operation.path)
            "reorder" -> {
                val order = operation.paths.orEmpty().filter(paths::contains)
                val rest = paths.filterNot(order::contains)
                paths.clear(); paths.addAll(order); paths.addAll(rest)
            }
            "set_layout" -> layout = requireNotNull(operation.layout).homeLayout()
        }
    }
    return paths to layout
}
