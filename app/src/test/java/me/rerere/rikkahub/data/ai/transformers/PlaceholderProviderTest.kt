package me.rerere.rikkahub.data.ai.transformers

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceholderProviderTest {
    @Test
    fun `volatile placeholders are not exposed`() {
        val keys = DefaultPlaceholderProvider.placeholders.keys
        assertFalse("cur_date" in keys)
        assertFalse("timezone" in keys)
        assertFalse("battery_level" in keys)
        assertTrue("model_id" in keys)
        assertTrue("nickname" in keys)
    }
}
