package top.maimaioo.cnbapp.android.ui.components

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem

/**
 * Miuix Backdrop 管线接入点：
 * - [LocalMiuixLayerBackdrop]：API 33+ 由 MainScreen 创建，其余版本为 null。
 * - [LocalMiuixBackdrop]：统一暴露给底栏玻璃组件（可为 null，调用方回退旧实现）。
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

/** 真玻璃悬浮底栏：仅由 API 33+ 分支调用；系统栏 inset 由外层统一处理。 */
@Composable
fun CnbGlassNavigationBar(
    items: List<GlassNavigationItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    alpha: Float = 0.6f,
) {
    GlassNavigationBar(
        items = items,
        selectedIndex = selectedIndex,
        onSelect = onSelect,
        backdrop = backdrop,
        modifier = modifier,
        defaultWindowInsetsPadding = false,
        alpha = alpha,
    )
}
