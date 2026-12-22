package top.maimaioo.cnbapp.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.darkColorScheme as miuixDarkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme as miuixLightColorScheme

/**
 * 主题接管：MiuixTheme(ThemeController) 管 Miuix 组件，MaterialTheme 同步同一色板给保留的
 * material3 组件（Text/TextButton/ListItem/FilterChip/AlertDialog 等）。
 *
 * 主题模式（跟随系统 / 浅色 / 深色 / 莫奈跟随系统 / 莫奈浅色 / 莫奈深色）、种子色、
 * 强调色由 [ThemeState] 提供，读取 State 值即触发重组，切换即生效。
 */
@Composable
fun CNBTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val mode = ThemeState.mode
    val seedIndex = ThemeState.seedIndex
    val accent = ThemeState.accent
    val effectiveDark = when (mode) {
        ThemeState.MODE_LIGHT, ThemeState.MODE_MONET_LIGHT -> false
        ThemeState.MODE_DARK, ThemeState.MODE_MONET_DARK, ThemeState.MODE_DARK_GRAY -> true
        else -> darkTheme
    }
    val grayBlack = mode == ThemeState.MODE_DARK_GRAY || mode == ThemeState.MODE_SYSTEM_GRAY
    val onAccent = if (accent.luminance() > 0.5f) Color.Black else Color.White

    val lightColors = miuixLightColorScheme().copy(
        primary = accent,
        primaryVariant = accent,
        onPrimary = onAccent,
        onPrimaryVariant = accent,
        background = Color(0xFFF5F5F5),
        surface = Color(0xFFFFFFFF),
        surfaceVariant = Color(0xFFEFEFEF),
    )
    val darkColors = if (grayBlack) {
        miuixDarkColorScheme().copy(
            primary = accent,
            primaryVariant = accent,
            onPrimary = onAccent,
            onPrimaryVariant = accent,
            background = Color(0xFF121212),
            surface = Color(0xFF1E1E1E),
            surfaceVariant = Color(0xFF2A2A2A),
        )
    } else {
        miuixDarkColorScheme().copy(
            primary = accent,
            primaryVariant = accent,
            onPrimary = onAccent,
            onPrimaryVariant = accent,
            background = Color(0xFF000000),
            surface = Color(0xFF000000),
            surfaceVariant = Color(0xFF1C1C1E),
        )
    }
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
    val controller = remember(mode, seedIndex, accent, effectiveDark) {
        ThemeController(
            colorSchemeMode = schemeMode,
            lightColors = lightColors,
            darkColors = darkColors,
            keyColor = keyColorFor(seedIndex),
            isDark = effectiveDark,
        )
    }
    MiuixTheme(controller = controller) {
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
