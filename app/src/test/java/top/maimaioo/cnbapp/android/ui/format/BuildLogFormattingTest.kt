package top.maimaioo.cnbapp.android.ui.format

import org.junit.Assert.assertEquals
import org.junit.Test

class BuildLogFormattingTest {
    @Test
    fun removesAnsiColorSequencesFromVisibleLogText() {
        assertEquals(
            "[ERROR] task failed",
            stripBuildLogAnsi("\u001B[31m[ERROR]\u001B[0m task failed"),
        )
    }

    @Test
    fun classifiesErrorWarningAndSuccessLinesWithoutCaseSensitivity() {
        assertEquals(BuildLogSeverity.ERROR, classifyBuildLogLine("[error] task failed"))
        assertEquals(BuildLogSeverity.WARNING, classifyBuildLogLine("WARNING: deprecated option"))
        assertEquals(BuildLogSeverity.SUCCESS, classifyBuildLogLine("BUILD SUCCESSFUL"))
        assertEquals(BuildLogSeverity.NORMAL, classifyBuildLogLine("Downloading dependencies"))
    }

    @Test
    fun classifiesAnsiColoredLinesUsingTheirVisibleContent() {
        assertEquals(
            BuildLogSeverity.WARNING,
            classifyBuildLogLine("\u001B[33mWARN\u001B[0m cache is unavailable"),
        )
    }
}
