package me.rerere.ai.provider.providers.google

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.UIMessage
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleThinkingConfigTest {
    private val provider = GoogleProvider(OkHttpClient())

    @Test
    fun `thinking level models resolve xhigh from model id and override`() {
        fun thinkingConfig(
            modelId: String,
            level: ReasoningLevel,
            supportsXHighOverride: Boolean? = null,
        ): JsonObject {
            val body = invokeBuildRequestBody(
                messages = listOf(UIMessage.user("hi")),
                params = TextGenerationParams(
                    model = Model(
                        modelId = modelId,
                        abilities = listOf(ModelAbility.REASONING),
                        supportsXHighOverride = supportsXHighOverride,
                    ),
                    reasoningLevel = level,
                ),
            )
            return body["generationConfig"]!!.jsonObject["thinkingConfig"]!!.jsonObject
        }

        assertNull(thinkingConfig("gemini-4-pro", ReasoningLevel.AUTO)["thinkingLevel"])
        assertNull(thinkingConfig("gemini-4-pro", ReasoningLevel.AUTO)["thinkingBudget"])
        assertNull(thinkingConfig("gemini-4-pro", ReasoningLevel.NOTSET)["thinkingLevel"])
        assertNull(thinkingConfig("gemini-4-pro", ReasoningLevel.NOTSET)["thinkingBudget"])
        assertEquals(
            "minimal",
            thinkingConfig("gemini-3-flash", ReasoningLevel.OFF)["thinkingLevel"]?.jsonPrimitive?.content
        )
        assertEquals("low", thinkingConfig("gemini-4-pro", ReasoningLevel.LOW)["thinkingLevel"]?.jsonPrimitive?.content)
        assertEquals(
            "medium",
            thinkingConfig("gemini-4-pro", ReasoningLevel.MEDIUM)["thinkingLevel"]?.jsonPrimitive?.content
        )
        assertEquals(
            "high",
            thinkingConfig("gemini-4-pro", ReasoningLevel.HIGH)["thinkingLevel"]?.jsonPrimitive?.content
        )
        assertEquals(
            "high",
            thinkingConfig("gemini-4-carbon", ReasoningLevel.XHIGH)["thinkingLevel"]?.jsonPrimitive?.content
        )
        assertEquals(
            "high",
            thinkingConfig("gemini-4-argon", ReasoningLevel.MAX)["thinkingLevel"]?.jsonPrimitive?.content
        )
        assertEquals(
            "xhigh",
            thinkingConfig("gemini-4-neon", ReasoningLevel.XHIGH)["thinkingLevel"]?.jsonPrimitive?.content
        )
        assertEquals(
            "xhigh",
            thinkingConfig("gemini-4-hydrogen", ReasoningLevel.MAX)["thinkingLevel"]?.jsonPrimitive?.content
        )
        assertEquals(
            "high",
            thinkingConfig("gemini-4-neon", ReasoningLevel.XHIGH, supportsXHighOverride = false)["thinkingLevel"]
                ?.jsonPrimitive?.content
        )
        assertEquals(
            "xhigh",
            thinkingConfig("gemini-4-carbon", ReasoningLevel.XHIGH, supportsXHighOverride = true)["thinkingLevel"]
                ?.jsonPrimitive?.content
        )
        assertTrue(
            thinkingConfig("gemini-4-neon", ReasoningLevel.MAX)["includeThoughts"]!!.jsonPrimitive.boolean
        )
    }

    @Test
    fun `legacy reasoning models continue using thinkingBudget`() {
        fun thinkingConfig(
            modelId: String,
            level: ReasoningLevel,
            supportsXHighOverride: Boolean? = null,
        ): JsonObject {
            val body = invokeBuildRequestBody(
                messages = listOf(UIMessage.user("hi")),
                params = TextGenerationParams(
                    model = Model(
                        modelId = modelId,
                        abilities = listOf(ModelAbility.REASONING),
                        supportsXHighOverride = supportsXHighOverride,
                    ),
                    reasoningLevel = level,
                ),
            )
            return body["generationConfig"]!!.jsonObject["thinkingConfig"]!!.jsonObject
        }

        val flashOff = thinkingConfig("gemini-2.5-flash", ReasoningLevel.OFF)
        assertEquals(0, flashOff["thinkingBudget"]?.jsonPrimitive?.int)
        assertFalse(flashOff["includeThoughts"]!!.jsonPrimitive.boolean)

        assertNull(thinkingConfig("gemini-2.5-pro", ReasoningLevel.AUTO)["thinkingBudget"])

        val proOff = thinkingConfig("gemini-2.5-pro", ReasoningLevel.OFF)
        assertNull(proOff["thinkingBudget"])
        assertTrue(proOff["includeThoughts"]!!.jsonPrimitive.boolean)

        assertEquals(
            16_000,
            thinkingConfig("gemini-2.5-pro", ReasoningLevel.XHIGH)["thinkingBudget"]?.jsonPrimitive?.int
        )
        assertEquals(
            16_000,
            thinkingConfig("gemini-2.5-pro", ReasoningLevel.XHIGH, supportsXHighOverride = true)["thinkingBudget"]
                ?.jsonPrimitive?.int
        )
        assertEquals(32_000, thinkingConfig("gemini-2.5-pro", ReasoningLevel.MAX)["thinkingBudget"]?.jsonPrimitive?.int)
        assertEquals(
            32_000,
            thinkingConfig("gemini-2.5-pro", ReasoningLevel.MAX, supportsXHighOverride = true)["thinkingBudget"]
                ?.jsonPrimitive?.int
        )
    }

    private fun invokeBuildRequestBody(
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): JsonObject {
        val method = GoogleProvider::class.java.getDeclaredMethod(
            "buildCompletionRequestBody",
            List::class.java,
            TextGenerationParams::class.java,
        )
        method.isAccessible = true
        return method.invoke(provider, messages, params) as JsonObject
    }
}
