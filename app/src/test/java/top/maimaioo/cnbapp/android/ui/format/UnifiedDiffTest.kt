package top.maimaioo.cnbapp.android.ui.format

import org.junit.Assert.*
import org.junit.Test

class UnifiedDiffTest {
    @Test
    fun replacementsContextAndMultipleHunksHaveIndependentLineNumbers() {
        val lines = parseUnifiedDiff("@@ -10,2 +20,2 @@ function\n-old line\n+new line\n context\n@@ -30 +40 @@\n-last\n+next")
        assertEquals(DiffLine("-old line", DiffLineKind.DELETED, oldNumber = 10), lines[1])
        assertEquals(DiffLine("+new line", DiffLineKind.ADDED, newNumber = 20), lines[2])
        assertEquals(DiffLine(" context", DiffLineKind.CONTEXT, 11, 21), lines[3])
        assertEquals(DiffLine("-last", DiffLineKind.DELETED, oldNumber = 30), lines[5])
        assertEquals(DiffLine("+next", DiffLineKind.ADDED, newNumber = 40), lines[6])
    }

    @Test
    fun headersAndMissingFinalNewlineDoNotIncrementSourceNumbers() {
        val lines = parseUnifiedDiff("--- a/README.md\r\n+++ b/README.md\r\n@@ -1 +1 @@\r\n-old\r\n\\ No newline at end of file\r\n+new")
        assertEquals(DiffLineKind.HEADER, lines[0].kind)
        assertEquals(DiffLineKind.HEADER, lines[1].kind)
        assertEquals(DiffLineKind.HEADER, lines[4].kind)
        assertEquals(1, lines.last().newNumber)
        assertNull(lines.last().oldNumber)
        assertFalse(lines.any { it.text.endsWith("\r") })
    }

    @Test
    fun addedFileAndLinesThatLookLikeHeadersRemainSourceChanges() {
        val lines = parseUnifiedDiff("@@ -0,0 +1,2 @@\n+++ heading\n+中文内容\n")
        assertEquals(DiffLine("+++ heading", DiffLineKind.ADDED, newNumber = 1), lines[1])
        assertEquals(DiffLine("+中文内容", DiffLineKind.ADDED, newNumber = 2), lines[2])
        assertNull(lines.last().oldNumber)
    }
}
