package top.maimaioo.cnbapp.android.ui.theme

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

data class SeedColor(val zh: String, val en: String, val color: Color)

/**
 * 主题配置全局状态：主题模式 / 种子色 / 强调色。
 * 读取 State 值即触发重组，切换后 MiuixTheme 与 MaterialTheme 同步刷新。
 */
object ThemeState {
    const val MODE_SYSTEM = 0
    const val MODE_LIGHT = 1
    const val MODE_DARK = 2
    const val MODE_MONET_SYSTEM = 3
    const val MODE_MONET_LIGHT = 4
    const val MODE_MONET_DARK = 5
    const val MODE_DARK_GRAY = 6
    const val MODE_SYSTEM_BLACK = 7
    const val MODE_SYSTEM_GRAY = 8

    const val DEFAULT_ACCENT = 0xFF3482FF.toInt()

    private const val PREFS = "theme_config"
    private const val KEY_MODE = "mode"
    private const val KEY_SEED = "seed_index"
    private const val KEY_ACCENT = "accent"

    var mode by mutableIntStateOf(MODE_SYSTEM)
    var seedIndex by mutableIntStateOf(0)
    var accentArgb by mutableIntStateOf(DEFAULT_ACCENT)

    val accent: Color get() = Color(accentArgb)

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        mode = prefs.getInt(KEY_MODE, MODE_SYSTEM)
        seedIndex = prefs.getInt(KEY_SEED, 0)
        accentArgb = prefs.getInt(KEY_ACCENT, DEFAULT_ACCENT)
    }

    fun save(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_MODE, mode)
            .putInt(KEY_SEED, seedIndex)
            .putInt(KEY_ACCENT, accentArgb)
            .apply()
    }
}

/** 种子色板：index=0 表示跟随壁纸（无色），index>=1 对应 KeyColors[index-1]。 */
val KeyColors = listOf(
    SeedColor("蓝", "Blue", Color(0xFF3482FF)),
    SeedColor("绿", "Green", Color(0xFF36D167)),
    SeedColor("紫", "Purple", Color(0xFF7C4DFF)),
    SeedColor("黄", "Yellow", Color(0xFFFFB21D)),
    SeedColor("橙", "Orange", Color(0xFFFF5722)),
    SeedColor("粉", "Pink", Color(0xFFE91E63)),
    SeedColor("青", "Cyan", Color(0xFF00BCD4)),
)

fun keyColorFor(index: Int): Color? = if (index <= 0) null else KeyColors.getOrNull(index - 1)?.color
