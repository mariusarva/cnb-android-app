package top.maimaioo.cnbapp.android.ui.format

/** 没有统计字段的文件不能用默认零冒充真实行数。 */
fun formatLineChanges(additions: Number?, deletions: Number?): String =
    if (additions != null && deletions != null) "+$additions / -$deletions" else "行改动未提供"
