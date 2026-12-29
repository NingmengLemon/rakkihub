package me.rerere.search

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchServiceOptionsTest {
    @Test
    fun `deepseek is the first addable search service`() {
        assertEquals(SearchServiceOptions.DeepSeekOptions::class, SearchServiceOptions.TYPES.keys.first())
        assertEquals(SearchServiceOptions.DeepSeekOptions::class, SearchServiceOptions.FACTORIES.keys.first())
    }
}
