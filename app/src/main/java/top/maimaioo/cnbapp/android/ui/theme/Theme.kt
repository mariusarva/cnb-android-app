package top.maimaioo.cnbapp.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeColorSpec
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle

/** 当前 Miuix 表面亮度判暗：dark 下 surface 亮度小于 0.5。 */
@Composable
@ReadOnlyComposable
fun isInDarkTheme(): Boolean = MiuixTheme.colorScheme.surface.luminance() < 0.5f

/**
 * 主题接管：MiuixTheme(ThemeController) 按种子色动态派生 Miuix 色板，MaterialTheme
 * 同步同一色板给保留的 material3 组件（Text/TextButton/ListItem/FilterChip/AlertDialog 等）。
 *
 * 主题模式（跟随系统/浅色/深色/莫奈跟随系统/莫奈浅色/莫奈深色/深色纯黑/深色灰黑）、
 * 种子色由 [ThemeState] 提供；纯黑模式仅在暗色派生色板基础上把 background/surface 置黑。
 */
@Composable
fun CNBTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val mode = ThemeState.mode
    val seedIndex = ThemeState.seedIndex
    val effectiveDark = when (mode) {
        ThemeState.MODE_LIGHT, ThemeState.MODE_MONET_LIGHT -> false
        ThemeState.MODE_DARK, ThemeState.MODE_MONET_DARK, ThemeState.MODE_DARK_GRAY -> true
        else -> darkTheme
    }
    val pureBlack = effectiveDark && (mode == ThemeState.MODE_DARK || mode == ThemeState.MODE_SYSTEM_BLACK)
    val schemeMode = when (mode) {
        ThemeState.MODE_LIGHT -> ColorSchemeMode.Light
        ThemeState.MODE_DARK -> ColorSchemeMode.Dark
        ThemeState.MODE_DARK_GRAY -> ColorSchemeMode.Dark
        ThemeState.MODE_SYSTEM_BLACK, ThemeState.MODE_SYSTEM_GRAY -> ColorSchemeMode.System
        ThemeState.MODE_MONET_SYSTEM -> ColorSchemeMode.MonetSystem
        ThemeState.MODE_MONET_LIGHT -> ColorSchemeMode.MonetLight
        ThemeState.MODE_MONET_DARK -> ColorSchemeMode.MonetDark
        else -> ColorSchemeMode.System
    }
    val controller = remember(mode, seedIndex, effectiveDark) {
        ThemeController(
            colorSchemeMode = schemeMode,
            keyColor = keyColorFor(seedIndex),
            isDark = effectiveDark,
            paletteStyle = ThemePaletteStyle.TonalSpot,
            colorSpec = ThemeColorSpec.Spec2025,
        )
    }
    MiuixTheme(controller = controller) {
        val cs0 = MiuixTheme.colorScheme
        MiuixTheme(colors = if (pureBlack) cs0.copy(background = Color.Black, surface = Color.Black) else cs0) {
            val cs = MiuixTheme.colorScheme
            val materialScheme = if (effectiveDark) {
                darkColorScheme(
                    primary = cs.primary,
                    onPrimary = cs.onPrimary,
                    background = cs.background,
                    onBackground = cs.onBackground,
                    surface = cs.surface,
                    onSurface = cs.onSurface,
                    surfaceVariant = cs.surfaceVariant,
                    onSurfaceVariant = cs.onSurfaceVariantSummary,
                    outline = cs.outline,
                )
            } else {
                lightColorScheme(
                    primary = cs.primary,
                    onPrimary = cs.onPrimary,
                    background = cs.background,
                    onBackground = cs.onBackground,
                    surface = cs.surface,
                    onSurface = cs.onSurface,
                    surfaceVariant = cs.surfaceVariant,
                    onSurfaceVariant = cs.onSurfaceVariantSummary,
                    outline = cs.outline,
                )
            }
            MaterialTheme(colorScheme = materialScheme) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalContentColor provides materialScheme.onSurface,
                    LocalDensity provides Density(
                        density = baseDensity.density,
                        fontScale = baseDensity.fontScale * 1.15f,
                    ),
                ) {
                    content()
                }
            }
        }
    }
}
