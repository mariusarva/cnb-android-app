package top.maimaioo.cnbapp.android.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import top.maimaioo.cnbapp.android.data.model.Repo

/** 首页和设置共用排序：手柄拖动、边缘自动滚动，同时提供无障碍上下移操作。 */
@Composable
internal fun SortableProjectList(
    repos: List<Repo>,
    title: String,
    onOrder: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
    bottomAlignedFooter: Boolean = false,
    before: LazyListScope.() -> Unit = {},
    after: LazyListScope.() -> Unit = {},
    onDraggingChanged: (Boolean) -> Unit = {},
    onRefresh: (() -> Unit)? = null,
    contentBottomPadding: Dp = 0.dp,
    itemSpacing: Dp = 12.dp,
    project: @Composable (Repo, (@Composable () -> Unit)?) -> Unit,
) {
    val listState = rememberLazyListState()
    var sorting by rememberSaveable { mutableStateOf(false) }
    val order = remember { mutableStateListOf<Repo>().apply { addAll(repos) } }
    var dragged by remember { mutableStateOf<String?>(null) }
    val currentOnDraggingChanged by rememberUpdatedState(onDraggingChanged)
    DisposableEffect(dragged != null) {
        currentOnDraggingChanged(dragged != null)
        onDispose { currentOnDraggingChanged(false) }
    }
    var origin by remember { mutableFloatStateOf(0f) }
    var distance by remember { mutableFloatStateOf(0f) }
    val currentOnOrder by rememberUpdatedState(onOrder)
    val edge = with(LocalDensity.current) { 56.dp.toPx() }
    LaunchedEffect(repos) {
        if (dragged == null) { order.clear(); order.addAll(repos) }
        if (repos.isEmpty()) sorting = false
    }
    BackHandler(sorting) { sorting = false }

    fun saveOrder() = currentOnOrder(order.map(Repo::path))
    fun move(path: String, target: Int) {
        val index = order.indexOfFirst { it.path == path }
        if (index >= 0 && target in order.indices && index != target) order.add(target, order.removeAt(index))
    }
    fun moveAtCenter() {
        val path = dragged ?: return
        val current = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == path } ?: return
        val center = origin + distance + current.size / 2f
        val target = listState.layoutInfo.visibleItemsInfo.firstOrNull {
            it.key != path && order.any { repo -> repo.path == it.key } && center in it.offset.toFloat()..(it.offset + it.size).toFloat()
        } ?: return
        move(path, order.indexOfFirst { it.path == target.key })
    }
    LaunchedEffect(dragged) {
        while (dragged != null && isActive) {
            val current = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == dragged }
            if (current != null) {
                val center = origin + distance + current.size / 2f
                val top = listState.layoutInfo.viewportStartOffset + edge
                val bottom = listState.layoutInfo.viewportEndOffset - edge
                val step = when { center < top -> -12f; center > bottom -> 12f; else -> 0f }
                if (step != 0f) { listState.scrollBy(step); moveAtCenter() }
            }
            delay(16)
        }
    }
    fun finishDrag() {
        dragged = null
        distance = 0f
        saveOrder()
    }

    LazyColumn(modifier = modifier.fillMaxSize().testTag("pinned-project-list"), state = listState,
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + contentBottomPadding),
        verticalArrangement = if (bottomAlignedFooter) BottomAlignedFooterArrangement(itemSpacing) else Arrangement.spacedBy(itemSpacing)) {
        before()
        item("pinned-heading") {
            Row(Modifier.fillMaxWidth().padding(bottom = 2.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onRefresh != null) CnbIconAction(Icons.Default.Refresh, "刷新", onClick = onRefresh, size = 32.dp)
                    if (repos.isNotEmpty()) CnbIconAction(
                        icon = if (sorting) Icons.Default.Check else Icons.Default.SwapVert,
                        contentDescription = if (sorting) "完成" else "排序",
                        onClick = { sorting = !sorting },
                        tint = if (sorting) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        size = 32.dp,
                    )
                }
            }
        }
        items(order, key = Repo::path) { repo ->
            val isDragged = dragged == repo.path
            Box(Modifier.testTag("pinned-project:${repo.path}").zIndex(if (isDragged) 1f else 0f)
                .graphicsLayer {
                    val item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == repo.path }
                    translationY = if (isDragged && item != null) origin + distance - item.offset else 0f
                }) {
                val handle: (@Composable () -> Unit)? = if (!sorting) null else {
                    {
                        Box(Modifier.size(48.dp).testTag("project-drag:${repo.path}")
                            .semantics {
                                contentDescription = "调整 ${repo.name.ifBlank { repo.path }} 的顺序"
                                customActions = listOf(
                                    CustomAccessibilityAction("上移") {
                                        move(repo.path, order.indexOfFirst { it.path == repo.path } - 1); saveOrder(); true
                                    },
                                    CustomAccessibilityAction("下移") {
                                        move(repo.path, order.indexOfFirst { it.path == repo.path } + 1); saveOrder(); true
                                    },
                                )
                            }
                            .pointerInput(repo.path, sorting) {
                                detectDragGestures(
                                    onDragStart = {
                                        listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == repo.path }?.let {
                                            dragged = repo.path; origin = it.offset.toFloat(); distance = 0f
                                        }
                                    },
                                    onDrag = { change, amount -> change.consume(); distance += amount.y; moveAtCenter() },
                                    onDragEnd = { finishDrag() }, onDragCancel = { finishDrag() },
                                )
                            }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.DragHandle, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                project(repo, handle)
            }
        }
        after()
    }
}

/** 内容不足一屏时将最后一项靠底；超出视口后仍按普通列表顺序滚动。 */
private class BottomAlignedFooterArrangement(override val spacing: Dp) : Arrangement.Vertical {

    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        var position = 0
        sizes.forEachIndexed { index, size ->
            outPositions[index] = if (index == sizes.lastIndex) maxOf(position, totalSize - size) else position
            position += size + spacing.roundToPx()
        }
    }
}
