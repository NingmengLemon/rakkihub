package me.rerere.ai.provider

import kotlinx.serialization.json.Json
import me.rerere.ai.registry.ModelRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelSerializationTest {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun `old model json leaves xhigh override unset`() {
        val oldModel = json.decodeFromString(
            Model.serializer(),
            """{"modelId":"gemini-4-pro","displayName":"Gemini 4 Pro","abilities":["REASONING"]}""",
        )
        assertNull(oldModel.supportsXHighOverride)
        val oldExplicit = json.decodeFromString(
            Model.serializer(),
            """{"modelId":"gemini-4-neon","supportsXHigh":true,"abilities":["REASONING"]}""",
        )
        assertNull(oldExplicit.supportsXHighOverride)

        val enabled = Model(modelId = "gemini-4-neon", supportsXHighOverride = true)
        val encoded = json.encodeToString(Model.serializer(), enabled)
        assertTrue(encoded.contains("\"supportsXHighOverride\":true"))
        assertEquals(true, json.decodeFromString(Model.serializer(), encoded).supportsXHighOverride)

        val disabled = Model(modelId = "gemini-4-neon", supportsXHighOverride = false)
        val encodedDisabled = json.encodeToString(Model.serializer(), disabled)
        assertTrue(encodedDisabled.contains("\"supportsXHighOverride\":false"))
        assertEquals(false, json.decodeFromString(Model.serializer(), encodedDisabled).supportsXHighOverride)
    }

    @Test
    fun `xhigh defaults follow the official Gemini model list`() {
        assertTrue(ModelRegistry.MODEL_SUPPORTS_XHIGH.getData("gemini-4-neon"))
        assertTrue(ModelRegistry.MODEL_SUPPORTS_XHIGH.getData("gemini-4-hydrogen"))
        assertFalse(ModelRegistry.MODEL_SUPPORTS_XHIGH.getData("gemini-4-carbon"))
        assertFalse(ModelRegistry.MODEL_SUPPORTS_XHIGH.getData("gemini-4-argon"))
        assertFalse(ModelRegistry.MODEL_SUPPORTS_XHIGH.getData("gemini-3.8-flash"))
    }
}
