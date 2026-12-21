package me.rerere.rikkahub.data.db.fts

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageIndexCorruptionTest {
    @Test
    fun `clean quick check result is not index corruption`() {
        assertFalse(isOnlyMessageIndexCorrupt(listOf("ok")))
        assertFalse(isOnlyMessageIndexCorrupt(emptyList()))
    }

    @Test
    fun `accepts FTS5 quick check errors`() {
        val ftsProblem = "malformed inverted index for FTS5 table main.message_fts"
        assertTrue(isOnlyMessageIndexCorrupt(listOf(ftsProblem)))
        assertTrue(isOnlyMessageIndexCorrupt(listOf("ok", ftsProblem)))
        assertTrue(isOnlyMessageIndexCorrupt(listOf("FTS5 table main.message_fts: malformed inverted index")))
    }

    @Test
    fun `rejects main database corruption and unrelated FTS5 tables`() {
        assertFalse(
            isOnlyMessageIndexCorrupt(
                listOf(
                    "*** in database main ***",
                    "malformed inverted index for FTS5 table main.message_fts",
                )
            )
        )
        assertFalse(isOnlyMessageIndexCorrupt(listOf("row 1 missing from index idx_message")))
        assertFalse(isOnlyMessageIndexCorrupt(listOf("malformed inverted index for FTS5 table main.other")))
    }
}
