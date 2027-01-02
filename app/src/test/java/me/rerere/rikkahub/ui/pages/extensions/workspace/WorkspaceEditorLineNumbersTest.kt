package me.rerere.rikkahub.ui.pages.extensions.workspace

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkspaceEditorLineNumbersTest {
    @Test
    fun computeLogicalLineStartsHandlesEmptySingleMultiAndTrailingNewline() {
        assertArrayEquals(intArrayOf(0), computeLogicalLineStarts(""))
        assertArrayEquals(intArrayOf(0), computeLogicalLineStarts("hello"))
        assertArrayEquals(intArrayOf(0, 6), computeLogicalLineStarts("hello\n"))
        assertArrayEquals(intArrayOf(0, 2, 4, 6), computeLogicalLineStarts("a\nb\nc\n"))
        assertArrayEquals(intArrayOf(0, 3, 6), computeLogicalLineStarts("a\r\nb\r\nc"))
    }

    @Test
    fun findVisibleLogicalLineRangeCoversWrappedAndMultiLineSpans() {
        // Line 0: [0..100) (long wrapped line), Line 1: [100..110), Line 2: [110..120), Line 3: [120..130)
        val starts = intArrayOf(0, 100, 110, 120)

        // Viewport starts mid-way through wrapped line 0 and ends on line 1
        assertEquals(
            0..1,
            findVisibleLogicalLineRange(starts, firstVisibleCharOffset = 45, lastVisibleCharOffset = 105)
        )

        // Viewport starts exactly at line 2 and ends beyond text length
        assertEquals(
            2..3,
            findVisibleLogicalLineRange(starts, firstVisibleCharOffset = 110, lastVisibleCharOffset = 500)
        )

        // Empty starts returns empty range
        assertEquals(IntRange.EMPTY, findVisibleLogicalLineRange(intArrayOf(), 0, 10))
    }

    @Test
    fun gutterDigitCountHasMinimumTwoDigits() {
        assertEquals(2, gutterDigitCount(0))
        assertEquals(2, gutterDigitCount(1))
        assertEquals(2, gutterDigitCount(99))
        assertEquals(3, gutterDigitCount(100))
        assertEquals(4, gutterDigitCount(1234))
    }
}
