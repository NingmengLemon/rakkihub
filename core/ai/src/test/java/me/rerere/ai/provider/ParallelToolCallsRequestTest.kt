package me.rerere.ai.provider

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.providers.claude.ClaudeProvider
import me.rerere.ai.provider.providers.openai.ChatCompletionsAPI
import me.rerere.ai.provider.providers.openai.ResponseAPI
import me.rerere.ai.provider.providers.openai.resolveResponseProviderCapabilities
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.util.KeyRoulette
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParallelToolCallsRequestTest {

    private val client = OkHttpClient()
    private val chatCompletions = ChatCompletionsAPI(client, KeyRoulette.default())
    private val responseApi = ResponseAPI(client)
    private val claude = ClaudeProvider(client)

    private val dummyTool = Tool(
        name = "search",
        description = "Search docs",
        parameters = { InputSchema.Obj(properties = JsonObject(emptyMap())) },
        execute = { emptyList() },
    )

    private val toolModel = Model(
        modelId = "test-model",
        abilities = listOf(ModelAbility.TOOL),
    )

    @Test
    fun `chat completions omits parallel_tool_calls by default and sets false when disabled with tools`() {
        val allowed = buildChatCompletionRequest(
            TextGenerationParams(
                model = toolModel,
                tools = listOf(dummyTool),
                allowParallelToolCalls = true,
            ),
        )
        assertFalse(allowed.containsKey("parallel_tool_calls"))

        val disabled = buildChatCompletionRequest(
            TextGenerationParams(
                model = toolModel,
                tools = listOf(dummyTool),
                allowParallelToolCalls = false,
            ),
        )
        assertEquals(false, disabled["parallel_tool_calls"]?.jsonPrimitive?.boolean)

        val noTools = buildChatCompletionRequest(
            TextGenerationParams(
                model = toolModel,
                tools = emptyList(),
                allowParallelToolCalls = false,
            ),
        )
        assertFalse(noTools.containsKey("parallel_tool_calls"))
    }

    @Test
    fun `responses api omits parallel_tool_calls by default and sets false only when tools are emitted`() {
        val capabilities = resolveResponseProviderCapabilities("https://api.openai.com/v1".toHttpUrl().host)

        val allowed = responseApi.buildRequestBody(
            capabilities = capabilities,
            messages = listOf(UIMessage.user("hi")),
            params = TextGenerationParams(
                model = toolModel,
                tools = listOf(dummyTool),
                allowParallelToolCalls = true,
            ),
            stream = false,
        )
        assertFalse(allowed.containsKey("parallel_tool_calls"))

        val disabledFunctionTool = responseApi.buildRequestBody(
            capabilities = capabilities,
            messages = listOf(UIMessage.user("hi")),
            params = TextGenerationParams(
                model = toolModel,
                tools = listOf(dummyTool),
                allowParallelToolCalls = false,
            ),
            stream = false,
        )
        assertEquals(false, disabledFunctionTool["parallel_tool_calls"]?.jsonPrimitive?.boolean)

        val disabledBuiltInSearch = responseApi.buildRequestBody(
            capabilities = capabilities,
            messages = listOf(UIMessage.user("hi")),
            params = TextGenerationParams(
                model = toolModel.copy(tools = setOf(BuiltInTools.Search)),
                tools = emptyList(),
                allowParallelToolCalls = false,
            ),
            stream = false,
        )
        assertEquals(false, disabledBuiltInSearch["parallel_tool_calls"]?.jsonPrimitive?.boolean)

        val unsupportedBuiltInOnly = responseApi.buildRequestBody(
            capabilities = capabilities,
            messages = listOf(UIMessage.user("hi")),
            params = TextGenerationParams(
                model = toolModel.copy(tools = setOf(BuiltInTools.UrlContext)),
                tools = emptyList(),
                allowParallelToolCalls = false,
            ),
            stream = false,
        )
        assertFalse(unsupportedBuiltInOnly.containsKey("tools"))
        assertFalse(unsupportedBuiltInOnly.containsKey("parallel_tool_calls"))
    }

    @Test
    fun `claude sets tool_choice disable_parallel_tool_use only when disabled with tools and lets customBody override`() {
        val allowed = buildClaudeRequest(
            TextGenerationParams(
                model = toolModel,
                tools = listOf(dummyTool),
                allowParallelToolCalls = true,
            ),
        )
        assertFalse(allowed.containsKey("tool_choice"))

        val disabled = buildClaudeRequest(
            TextGenerationParams(
                model = toolModel,
                tools = listOf(dummyTool),
                allowParallelToolCalls = false,
            ),
        )
        val toolChoice = disabled["tool_choice"]?.jsonObject
        assertNotNull(toolChoice)
        assertEquals("auto", toolChoice?.get("type")?.jsonPrimitive?.content)
        assertEquals(true, toolChoice?.get("disable_parallel_tool_use")?.jsonPrimitive?.boolean)

        val noTools = buildClaudeRequest(
            TextGenerationParams(
                model = toolModel,
                tools = emptyList(),
                allowParallelToolCalls = false,
            ),
        )
        assertFalse(noTools.containsKey("tool_choice"))

        val overridden = buildClaudeRequest(
            TextGenerationParams(
                model = toolModel,
                tools = listOf(dummyTool),
                allowParallelToolCalls = false,
                customBody = listOf(
                    CustomBody(
                        key = "tool_choice",
                        value = buildJsonObject {
                            put("type", "none")
                        },
                    ),
                ),
            ),
        )
        assertEquals(JsonPrimitive("none"), overridden["tool_choice"]?.jsonObject?.get("type"))
        assertTrue(overridden["tool_choice"]?.jsonObject?.containsKey("disable_parallel_tool_use") != true)
    }

    private fun buildChatCompletionRequest(params: TextGenerationParams): JsonObject {
        val method = ChatCompletionsAPI::class.java.getDeclaredMethod(
            "buildChatCompletionRequest",
            List::class.java,
            TextGenerationParams::class.java,
            ProviderSetting.OpenAI::class.java,
            Boolean::class.javaPrimitiveType,
        )
        method.isAccessible = true
        return method.invoke(
            chatCompletions,
            listOf(UIMessage.user("hi")),
            params,
            ProviderSetting.OpenAI(),
            false,
        ) as JsonObject
    }

    private fun buildClaudeRequest(params: TextGenerationParams): JsonObject {
        val method = ClaudeProvider::class.java.getDeclaredMethod(
            "buildMessageRequest",
            ProviderSetting.Claude::class.java,
            List::class.java,
            TextGenerationParams::class.java,
            Boolean::class.javaPrimitiveType!!,
        )
        method.isAccessible = true
        return method.invoke(
            claude,
            ProviderSetting.Claude(),
            listOf(UIMessage.user("hi")),
            params,
            false,
        ) as JsonObject
    }
}
