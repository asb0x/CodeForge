package io.codeforge.android.core.ai.network

import io.codeforge.android.core.ai.model.AiCapabilities
import io.codeforge.android.core.ai.model.AiContentPart
import io.codeforge.android.core.ai.model.AiMessage
import io.codeforge.android.core.ai.model.AiRequest
import io.codeforge.android.core.ai.model.AiRole
import io.codeforge.android.core.ai.model.AiToolCall
import io.codeforge.android.core.ai.model.AiToolDefinition
import io.codeforge.android.core.ai.security.ToolCallValidator
import io.codeforge.android.core.common.AppResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.UUID

data class AdaptedAiRequest(
    val request: AiRequest,
    val usedJsonToolFallback: Boolean,
    val degradedFeatures: List<String>,
)

/**
 * Normalizes an [AiRequest] to match a provider's declared [AiCapabilities]:
 * - Drops image parts when vision is unsupported.
 * - Falls back to JSON-in-prompt (or plain mode) when native tool calling is unsupported.
 * - Disables streaming when streaming is unsupported.
 */
object CapabilityAdapter {
    private val json = Json { ignoreUnknownKeys = true }

    fun adapt(request: AiRequest, capabilities: AiCapabilities): AdaptedAiRequest {
        val degraded = mutableListOf<String>()
        var messages = request.messages

        if (!capabilities.vision && messages.any { m -> m.parts.any { it is AiContentPart.ImageBase64 } }) {
            degraded += "vision_dropped"
            messages = messages.map { msg ->
                val kept = msg.parts.map { part ->
                    when (part) {
                        is AiContentPart.Text -> part
                        is AiContentPart.ImageBase64 -> AiContentPart.Text("[Image omitted: active model does not support vision]")
                    }
                }
                msg.copy(parts = kept)
            }
        }

        var tools = request.tools
        var usedJsonFallback = false
        if (tools.isNotEmpty() && !capabilities.toolCalling) {
            degraded += "tool_calling_json_fallback"
            usedJsonFallback = true
            val fallbackInstruction = buildJsonToolFallbackInstruction(tools)
            messages = listOf(AiMessage(AiRole.SYSTEM, fallbackInstruction)) + messages
            tools = emptyList()
        }

        val stream = request.stream && capabilities.streaming
        if (request.stream && !capabilities.streaming) {
            degraded += "streaming_disabled"
        }

        return AdaptedAiRequest(
            request = request.copy(
                messages = messages,
                tools = tools,
                stream = stream,
            ),
            usedJsonToolFallback = usedJsonFallback,
            degradedFeatures = degraded,
        )
    }

    /**
     * Extracts a single structured JSON tool call from assistant output ONLY when JSON-in-prompt
     * fallback was intentionally enabled and validates it strictly via [ToolCallValidator].
     */
    fun parseFallbackToolCall(
        assistantOutput: String,
        allowedTools: List<AiToolDefinition>,
        projectRoot: File? = null,
    ): AiToolCall? {
        val trimmed = assistantOutput.trim()
        val jsonBlock = if (trimmed.startsWith("```")) {
            trimmed.lines()
                .drop(1)
                .takeWhile { !it.trimStart().startsWith("```") }
                .joinToString("\n")
                .trim()
        } else {
            trimmed
        }
        if (!jsonBlock.startsWith("{") || !jsonBlock.endsWith("}")) return null
        val obj = runCatching { json.parseToJsonElement(jsonBlock).jsonObject }.getOrNull() ?: return null
        val toolName = obj["tool"]?.jsonPrimitive?.content ?: return null
        val args = obj["arguments"] as? JsonObject ?: JsonObject(emptyMap())
        val candidate = AiToolCall(
            id = "fallback_${UUID.randomUUID().toString().take(8)}",
            name = toolName,
            argumentsJson = args,
        )
        return when (ToolCallValidator.validate(candidate, allowedTools, projectRoot)) {
            is AppResult.Success -> candidate
            is AppResult.Error -> null
        }
    }

    private fun buildJsonToolFallbackInstruction(tools: List<AiToolDefinition>): String {
        val toolList = tools.joinToString("\n") { t ->
            "- ${t.name}: ${t.description} | schema=${t.parametersSchema}"
        }
        return """
            Native tool-calling is unavailable on this model. If you need to invoke a tool, respond ONLY with a single JSON object matching:
            {"tool":"<tool_name>","arguments":{...}}
            Available tools:
            $toolList
            If no tool call is needed, answer in plain text.
        """.trimIndent()
    }
}
