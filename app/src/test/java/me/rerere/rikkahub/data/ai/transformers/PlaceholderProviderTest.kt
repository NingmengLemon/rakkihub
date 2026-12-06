package me.rerere.rikkahub.data.ai.transformers

import me.rerere.rikkahub.data.datastore.DEFAULT_ASSISTANTS
import org.junit.Assert.assertEquals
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

    @Test
    fun `default assistant prompt only uses registered placeholders`() {
        val prompt = DEFAULT_ASSISTANTS[1].systemPrompt
        val used = Regex("""\{\{([^}]+)\}\}""")
            .findAll(prompt)
            .map { it.groupValues[1] }
            .toSet()
        val registered = DefaultPlaceholderProvider.placeholders.keys
        assertTrue("unknown placeholders: ${used - registered}", used.all { it in registered })
        assertEquals(
            setOf("char", "model_name", "locale", "device_info", "system_version", "user"),
            used,
        )
    }
}
