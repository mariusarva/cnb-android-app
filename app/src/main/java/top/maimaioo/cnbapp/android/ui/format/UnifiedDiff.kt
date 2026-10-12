package top.maimaioo.cnbapp.android.ui.format

enum class DiffLineKind { CONTEXT, ADDED, DELETED, HUNK, HEADER }

data class DiffLine(
    val text: String,
    val kind: DiffLineKind,
    val oldNumber: Int? = null,
    val newNumber: Int? = null,
)

/** 解析 unified diff 行号；文件头、hunk 和无末尾换行标记不占用源码行号。 */
fun parseUnifiedDiff(patch: String): List<DiffLine> {
    var oldNumber: Int? = null
    var newNumber: Int? = null
    return patch.lineSequence().map { raw ->
        val text = raw.removeSuffix("\r")
        val hunk = HUNK_HEADER.find(text)
        when {
            hunk != null -> {
                oldNumber = hunk.groupValues[1].toIntOrNull()
                newNumber = hunk.groupValues[2].toIntOrNull()
                DiffLine(text, DiffLineKind.HUNK)
            }
            oldNumber == null || newNumber == null || text.startsWith("\\") ->
                DiffLine(text, DiffLineKind.HEADER)
            text.startsWith("+") -> DiffLine(text, DiffLineKind.ADDED, newNumber = newNumber).also {
                newNumber = newNumber?.plus(1)
            }
            text.startsWith("-") -> DiffLine(text, DiffLineKind.DELETED, oldNumber = oldNumber).also {
                oldNumber = oldNumber?.plus(1)
            }
            text.startsWith(" ") -> DiffLine(text, DiffLineKind.CONTEXT, oldNumber, newNumber).also {
                oldNumber = oldNumber?.plus(1)
                newNumber = newNumber?.plus(1)
            }
            else -> DiffLine(text, DiffLineKind.HEADER)
        }
    }.toList()
}

private val HUNK_HEADER = Regex("^@@ -(\\d+)(?:,\\d+)? \\+(\\d+)(?:,\\d+)? @@")
