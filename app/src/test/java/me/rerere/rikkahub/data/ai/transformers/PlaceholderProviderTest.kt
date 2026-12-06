package me.rerere.rikkahub.data.ai.transformers

import me.rerere.rikkahub.data.datastore.DEFAULT_ASSISTANTS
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
    fun `default assistant prompts only use registered placeholders`() {
        val patterns = listOf(
            Regex("""\{\{([^{}]+)\}\}"""),
            Regex("""\{([^{}]+)\}"""),
        )
        val registered = DefaultPlaceholderProvider.placeholders.keys
        DEFAULT_ASSISTANTS
            .map { it.systemPrompt }
            .filter { it.isNotBlank() }
            .forEach { prompt ->
                val used = patterns
                    .flatMap { pattern -> pattern.findAll(prompt).map { it.groupValues[1] }.toList() }
                    .toSet()
                assertTrue("unknown placeholders: ${used - registered}", used.all { it in registered })
            }
    }
}
