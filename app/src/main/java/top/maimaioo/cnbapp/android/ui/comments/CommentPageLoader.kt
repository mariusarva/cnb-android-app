package top.maimaioo.cnbapp.android.ui.comments

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import top.maimaioo.cnbapp.android.data.model.Note
import top.maimaioo.cnbapp.android.data.model.commentIdentity
import top.maimaioo.cnbapp.android.data.model.hasPendingNpcStatus

internal const val COMMENT_PAGE_SIZE = 100

internal data class CommentPageResult(
    val comments: List<Note>,
    val lastPage: Int,
    val replace: Boolean,
    val pendingNpcPages: Set<Int>,
)

/** 服务端回显后移除本地待确认项；增量刷新替换同 ID 评论，以同步 NPC 状态。 */
internal fun mergeCommentSnapshot(
    existing: List<Note>,
    received: List<Note>,
    unconfirmed: MutableList<Note>,
    replace: Boolean,
): List<Note> {
    val receivedIds = received.mapTo(hashSetOf()) { it.commentIdentity() }
    unconfirmed.removeAll { it.commentIdentity() in receivedIds }
    val merged = if (replace) received else {
        val updates = received.associateBy { it.commentIdentity() }
        val existingIds = existing.mapTo(hashSetOf()) { it.commentIdentity() }
        existing.map { updates[it.commentIdentity()] ?: it } +
            received.filter { it.commentIdentity() !in existingIds }
    }
    return (merged + unconfirmed).distinctBy { it.commentIdentity() }
}

/** Issue/PR 共用分页：首次与手动刷新全量，自动只读首尾及尚未结束的 NPC 所在页。 */
internal suspend fun loadCommentPages(
    automatic: Boolean,
    loaded: Boolean,
    lastPage: Int,
    pendingNpcPages: Set<Int>,
    onProgress: (List<Note>) -> Unit,
    fetch: suspend (Int) -> List<Note>,
): CommentPageResult {
    val pages = sortedMapOf<Int, List<Note>>()
    val seen = hashSetOf<String>()
    val nextPendingPages = pendingNpcPages.toMutableSet()
    var lastRequestStartedAt: Long? = null

    suspend fun read(page: Int): List<Note> {
        lastRequestStartedAt?.let { previous ->
            delay((500L - (android.os.SystemClock.elapsedRealtime() - previous)).coerceAtLeast(0L))
        }
        lastRequestStartedAt = android.os.SystemClock.elapsedRealtime()
        val batch = fetch(page)
        currentCoroutineContext().ensureActive()
        val unique = batch.filter { seen.add(it.commentIdentity()) }
        check(batch.isEmpty() || unique.isNotEmpty()) { "评论分页重复，请稍后重试" }
        pages[page] = unique
        if (batch.any { it.hasPendingNpcStatus }) nextPendingPages += page else nextPendingPages -= page
        if (!loaded) onProgress(pages.values.flatten())
        return batch
    }

    val first = read(1)
    var replace = !automatic || !loaded || first.isEmpty()
    if (first.isEmpty()) return CommentPageResult(emptyList(), 0, true, emptySet())
    var page = if (replace) 2 else (lastPage - 1).coerceAtLeast(2)
    val tailStart = page
    var tailRead = false
    var lastNonEmpty = 1
    while (true) {
        val batch = read(page)
        if (batch.isEmpty()) {
            // 大量删除可能令尾页消失；全量回读可同步前移的评论。
            if (!replace && !tailRead && tailStart > 2) {
                replace = true
                page = 2
                continue
            }
            break
        }
        tailRead = true
        lastNonEmpty = page
        check(page < 1_000) { "评论分页过多，请稍后重试" }
        page++
    }
    if (!replace) {
        // 旧评论中的 NPC 可能仍在运行，不能只刷新最新评论而冻结旧状态。
        pendingNpcPages.filter { it > 1 && it < tailStart }.sorted().forEach { read(it) }
    }
    val pending = if (replace) {
        pages.filterValues { notes -> notes.any { it.hasPendingNpcStatus } }.keys
    } else nextPendingPages.filterTo(mutableSetOf()) { it <= lastNonEmpty }
    return CommentPageResult(pages.values.flatten(), lastNonEmpty, replace, pending)
}
