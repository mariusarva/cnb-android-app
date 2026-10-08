package top.maimaioo.cnbapp.android.ui.format

internal enum class BuildLogSeverity {
    ERROR,
    WARNING,
    SUCCESS,
    NORMAL,
}

private val ansiControlSequence = Regex("\\u001B\\[[0-?]*[ -/]*[@-~]")
private val errorLogPattern = Regex("\\b(ERROR|ERR|FATAL|FAILED|FAILURE|EXCEPTION)\\b", RegexOption.IGNORE_CASE)
private val warningLogPattern = Regex("\\b(WARN|WARNING)\\b", RegexOption.IGNORE_CASE)
private val successLogPattern = Regex("\\b(SUCCESS|SUCCESSFUL|PASSED|SUCCEEDED)\\b", RegexOption.IGNORE_CASE)

internal fun stripBuildLogAnsi(line: String): String = ansiControlSequence.replace(line, "")

internal fun classifyBuildLogLine(line: String): BuildLogSeverity {
    val plainLine = stripBuildLogAnsi(line)
    return when {
        errorLogPattern.containsMatchIn(plainLine) -> BuildLogSeverity.ERROR
        warningLogPattern.containsMatchIn(plainLine) -> BuildLogSeverity.WARNING
        successLogPattern.containsMatchIn(plainLine) -> BuildLogSeverity.SUCCESS
        else -> BuildLogSeverity.NORMAL
    }
}
