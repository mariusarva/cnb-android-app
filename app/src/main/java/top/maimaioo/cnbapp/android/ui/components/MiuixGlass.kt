package top.maimaioo.cnbapp.android.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassCardDefaults
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDropdownPopup
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.glass.glass
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Miuix Backdrop 管线接入点：
 * - [LocalMiuixLayerBackdrop]：API 33+ 由 CNBAuthGraph 创建，其余版本为 null。
 * - [LocalMiuixBackdrop]：统一暴露给页面内玻璃组件（可为 null，调用方回退旧实现）。
 */
val LocalMiuixLayerBackdrop = compositionLocalOf<LayerBackdrop?> { null }
val LocalMiuixBackdrop = compositionLocalOf<Backdrop?> { null }

val isGlassSupported: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

/** 仅 API 33+ 创建 LayerBackdrop；低版本返回 null，全部走旧组件。 */
@Composable
fun rememberCnbLayerBackdrop(): LayerBackdrop? =
    if (isGlassSupported) rememberLayerBackdrop() else null

/** 把页面内容捕获进 backdrop 层；低版本 / backdrop 为 null 时不施加任何修饰。 */
fun Modifier.cnbLayerBackdrop(backdrop: LayerBackdrop?): Modifier =
    if (backdrop != null) this.layerBackdrop(backdrop) else this

fun cnbGlassShape(radius: Dp): GlassShape {
    val corner = CornerSize(radius)
    return GlassShape(corner, corner, corner, corner)
}

/** 真玻璃卡片：API 33+ 用 Modifier.glass 采样 backdrop；否则回退 Miuix GlassCard。 */
@Composable
fun CnbGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = GlassCardDefaults.CornerRadius,
    insideMargin: PaddingValues = PaddingValues(0.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val backdrop = LocalMiuixBackdrop.current
    if (isGlassSupported && backdrop != null) {
        CnbGlassCard33(backdrop, modifier, cornerRadius, insideMargin, onClick, content)
    } else {
        GlassCard(
            modifier = modifier,
            cornerRadius = cornerRadius,
            insideMargin = insideMargin,
            onClick = onClick,
            content = content,
        )
    }
}

@Composable
private fun CnbGlassCard33(
    backdrop: Backdrop,
    modifier: Modifier,
    cornerRadius: Dp,
    insideMargin: PaddingValues,
    onClick: (() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = remember(cornerRadius) { cnbGlassShape(cornerRadius) }
    val fallbackColor = MiuixTheme.colorScheme.surfaceContainer
    var surface = modifier
        .background(fallbackColor, shape)
        .glass(backdrop = backdrop, shape = shape)
        .clip(shape)
    if (onClick != null) surface = surface.clickable(onClick = onClick)
    Column(modifier = surface.padding(insideMargin), content = content)
}

/** 真玻璃悬浮底栏（5 tab 胶囊）：仅由 API 33+ 分支调用。 */
@Composable
fun CnbGlassNavigationBar(
    items: List<GlassNavigationItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
) {
    GlassNavigationBar(
        items = items,
        selectedIndex = selectedIndex,
        onSelect = onSelect,
        backdrop = backdrop,
        modifier = modifier,
    )
}

/** 真玻璃下拉菜单：锚定在锚点控件窗口坐标上。仅由 API 33+ 分支调用。 */
@Composable
fun BoxScope.CnbGlassDropdownMenu(
    show: Boolean,
    onDismissRequest: () -> Unit,
    anchorBounds: Rect,
    backdrop: Backdrop,
    content: @Composable ColumnScope.() -> Unit,
) {
    GlassDropdownPopup(
        show = show,
        onDismissRequest = onDismissRequest,
        anchorBounds = anchorBounds,
        backdrop = backdrop,
        content = content,
    )
}

/** 真玻璃对话框：使用 Miuix GlassDialog，仅由 API 33+ 分支调用。 */
@Composable
fun CnbGlassDialog(
    backdrop: Backdrop,
    onDismissRequest: () -> Unit,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    GlassDialog(
        onDismissRequest = onDismissRequest,
        show = true,
        backdrop = backdrop,
        title = title,
        renderInRootScaffold = false,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

/** 全屏玻璃表面（文件 diff 等全屏对话框）：仅由 API 33+ 分支调用。 */
@Composable
fun CnbGlassFullScreenSurface(
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val shape = remember { cnbGlassShape(0.dp) }
    Box(
        modifier = modifier
            .background(MiuixTheme.colorScheme.surface, shape)
            .glass(backdrop = backdrop, shape = shape),
    ) {
        content()
    }
}
