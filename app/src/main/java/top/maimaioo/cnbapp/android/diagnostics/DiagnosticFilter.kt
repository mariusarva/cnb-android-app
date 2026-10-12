package top.maimaioo.cnbapp.android.diagnostics

import java.util.Locale

/** 控制台显示和复制共用的参数筛选；筛选输入只保留在界面，不写入诊断日志。 */
data class DiagnosticFilter(
    val categories: Set<String> = emptySet(),
    val levels: Set<DiagnosticLevel> = emptySet(),
    val results: Set<DiagnosticResult> = emptySet(),
    val queries: List<String> = emptyList(),
    val isValid: Boolean = true,
) {
    fun matches(entry: DiagnosticEntry): Boolean = isValid &&
        (categories.isEmpty() || entry.category.lowercase(Locale.ROOT) in categories) &&
        (levels.isEmpty() || entry.level in levels) &&
        (results.isEmpty() || entry.result in results) &&
        queries.all { entry.asLogMessage().contains(it, ignoreCase = true) }

    companion object {
        /** category/level/result 支持逗号多值；query 和普通关键词按文字匹配。 */
        fun parse(parameters: String): DiagnosticFilter {
            val categories = mutableSetOf<String>()
            val levels = mutableSetOf<DiagnosticLevel>()
            val results = mutableSetOf<DiagnosticResult>()
            val queries = mutableListOf<String>()
            var isValid = true
            val tokens = Regex("(?:[^\\s\"]+|\"[^\"]*\")+").findAll(parameters)
            tokens.forEach { match ->
                val token = match.value
                val key = token.substringBefore('=', missingDelimiterValue = "")
                    .lowercase(Locale.ROOT)
                val value = token.substringAfter('=', missingDelimiterValue = token)
                    .removeSurrounding("\"")
                when (key) {
                    "category" -> {
                        val values = value.split(',').filter(String::isNotBlank)
                        if (values.isEmpty()) isValid = false
                        categories += values.map { it.lowercase(Locale.ROOT) }
                    }
                    "level" -> {
                        val values = value.split(',')
                        values.forEach { name ->
                            val level = DiagnosticLevel.entries.firstOrNull {
                                it.name.equals(name, ignoreCase = true)
                            }
                            if (level == null) isValid = false else levels += level
                        }
                    }
                    "result" -> {
                        val values = value.split(',')
                        values.forEach { name ->
                            val result = DiagnosticResult.entries.firstOrNull {
                                it.name.equals(name, ignoreCase = true)
                            }
                            if (result == null) isValid = false else results += result
                        }
                    }
                    "query" -> if (value.isNotBlank()) queries += value
                    else -> queries += token.removeSurrounding("\"")
                }
            }
            return DiagnosticFilter(categories, levels, results, queries, isValid)
        }
    }
}
