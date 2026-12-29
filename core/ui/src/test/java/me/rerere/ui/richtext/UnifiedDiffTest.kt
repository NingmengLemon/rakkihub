package me.rerere.ui.richtext

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedDiffTest {
    @Test
    fun `hunk lines get old and new line numbers`() {
        val diff = """
            --- a/file.kt
            +++ b/file.kt
            @@ -1,3 +2,4 @@
             context
            -old
            +new
            +extra
             tail
        """.trimIndent()

        val entries = parseUnifiedDiff(diff).entries

        assertEquals(
            listOf(
                DiffEntry.Line(DiffLineKind.CONTEXT, oldLine = 1, newLine = 2, content = "context"),
                DiffEntry.Line(DiffLineKind.REMOVED, oldLine = 2, newLine = null, content = "old"),
                DiffEntry.Line(DiffLineKind.ADDED, oldLine = null, newLine = 3, content = "new"),
                DiffEntry.Line(DiffLineKind.ADDED, oldLine = null, newLine = 4, content = "extra"),
                DiffEntry.Line(DiffLineKind.CONTEXT, oldLine = 3, newLine = 5, content = "tail"),
            ),
            entries,
        )
    }

    @Test
    fun `multiple hunks add a gap and reset line numbers`() {
        val diff = """
            --- a/file.kt
            +++ b/file.kt
            @@ -1 +1 @@
            -a
            +b
            @@ -10 +10,2 @@
             x
            +y
        """.trimIndent()

        val entries = parseUnifiedDiff(diff).entries

        assertEquals(
            listOf(
                DiffEntry.Line(DiffLineKind.REMOVED, oldLine = 1, newLine = null, content = "a"),
                DiffEntry.Line(DiffLineKind.ADDED, oldLine = null, newLine = 1, content = "b"),
                DiffEntry.HunkGap("@@ -10 +10,2 @@"),
                DiffEntry.Line(DiffLineKind.CONTEXT, oldLine = 10, newLine = 10, content = "x"),
                DiffEntry.Line(DiffLineKind.ADDED, oldLine = null, newLine = 11, content = "y"),
            ),
            entries,
        )
    }

    @Test
    fun `no newline notes stay outside line numbering`() {
        val diff = """
            --- a/file.kt
            +++ b/file.kt
            @@ -1,1 +1,1 @@
            -old
            \ No newline at end of file
            +new
            \ No newline at end of file
        """.trimIndent()

        val entries = parseUnifiedDiff(diff).entries

        assertEquals(
            listOf(
                DiffEntry.Line(DiffLineKind.REMOVED, oldLine = 1, newLine = null, content = "old"),
                DiffEntry.Note("\\ No newline at end of file"),
                DiffEntry.Line(DiffLineKind.ADDED, oldLine = null, newLine = 1, content = "new"),
                DiffEntry.Note("\\ No newline at end of file"),
            ),
            entries,
        )
    }

    @Test
    fun `long code content is truncated`() {
        val diff = "@@ -0,0 +1,1 @@\n+" + "x".repeat(50)

        val line = parseUnifiedDiff(diff, maxLineChars = 10).entries.single() as DiffEntry.Line

        assertEquals("x".repeat(10) + "…", line.content)
    }

    @Test
    fun `non hunk input keeps its raw lines`() {
        val entries = parseUnifiedDiff("+a\n-b\n").entries

        assertEquals(
            listOf(
                DiffEntry.Line(DiffLineKind.CONTEXT, oldLine = null, newLine = null, content = "+a"),
                DiffEntry.Line(DiffLineKind.CONTEXT, oldLine = null, newLine = null, content = "-b"),
            ),
            entries,
        )
        assertTrue(entries.all { it is DiffEntry.Line })
    }
}
