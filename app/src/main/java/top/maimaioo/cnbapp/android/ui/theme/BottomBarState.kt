package top.maimaioo.cnbapp.android.ui.theme

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 主界面底部导航可见性配置。
 * 持久化在 ui_config 的 bottom_hidden（隐藏的 route 集合），始终至少保留 1 项可见。
 */
object BottomBarState {
    val ALL = listOf("home", "repos", "issues", "builds", "profile")

    private const val PREFS = "ui_config"
    private const val KEY_HIDDEN = "bottom_hidden"

    var hidden by mutableStateOf(setOf<String>())
        private set

    fun load(context: Context) {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_HIDDEN, emptySet())
            .orEmpty()
        hidden = sanitize(saved)
    }

    fun setVisible(context: Context, route: String, visible: Boolean) {
        if (route !in ALL) return
        val current = hidden
        val next = current.toMutableSet()
        if (visible) {
            next.remove(route)
        } else {
            // 至少保留 1 项：只剩 1 项可见时忽略隐藏请求
            val visibleCount = ALL.count { it !in current }
            if (route !in current && visibleCount <= 1) return
            next.add(route)
        }
        hidden = sanitize(next)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putStringSet(KEY_HIDDEN, hidden)
            .apply()
    }

    fun isVisible(route: String): Boolean = route !in hidden

    private fun sanitize(raw: Set<String>): Set<String> {
        val clean = raw.filter { it in ALL }.toMutableSet()
        if (ALL.all { it in clean }) clean.remove(ALL.first())
        return clean
    }
}
