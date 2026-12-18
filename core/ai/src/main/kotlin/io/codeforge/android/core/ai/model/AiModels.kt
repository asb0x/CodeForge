package io.codeforge.android.core.ai.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
enum class AiProviderType {
    OPENAI_COMPATIBLE,
    ANTHROPIC,
    GEMINI,
    OLLAMA,
    ON_DEVICE,
}

@Serializable
enum class AiProviderMode {
    CLOUD,
    LOCAL_NETWORK,
    ON_DEVICE,
}

sealed interface AiPrivacyBadge {
    data class Cloud(val providerName: String) : AiPrivacyBadge
    data class Local(val label: String) : AiPrivacyBadge
}

@Serializable
data class AiCapabilities(
    val streaming: Boolean,
    val toolCalling: Boolean,
    val vision: Boolean,
    val structuredOutput: Boolean,
    val maxContextTokens: Int,
    val supportsEmbeddings: Boolean = false,
)

@Serializable
data class AiModelInfo(
    val id: String,
    val displayName: String,
    val providerType: AiProviderType,
    val contextWindowTokens: Int = 8192,
    val supportsToolCalling: Boolean = false,
    val supportsVision: Boolean = false,
    val estimatedParamBillions: Double? = null,
)

@Serializable
data class AiProviderConfig(
    val id: String,
    val name: String,
    val type: AiProviderType,
    val mode: AiProviderMode,
    val endpoint: String,
    val defaultModelId: String,
    val temperature: Double = 0.2,
    val maxOutputTokens: Int = 2048,
    val requestTimeoutSeconds: Int = 60,
    val enabled: Boolean = true,
    val supportsEmbeddings: Boolean = false,
    val customHeaders: Map<String, String> = emptyMap(),
) {
    fun privacyBadge(): AiPrivacyBadge = when (mode) {
        AiProviderMode.CLOUD -> AiPrivacyBadge.Cloud(name)
        AiProviderMode.LOCAL_NETWORK -> AiPrivacyBadge.Local("LOCAL · $name")
        AiProviderMode.ON_DEVICE -> AiPrivacyBadge.Local("ON-DEVICE")
    }
}

enum class AiRole {
    SYSTEM,
    USER,
    ASSISTANT,
    TOOL,
}

sealed interface AiContentPart {
    data class Text(val text: String) : AiContentPart
    data class ImageBase64(val mimeType: String, val base64Data: String) : AiContentPart
}

@Serializable
data class AiToolCall(
    val id: String,
    val name: String,
    val argumentsJson: JsonObject,
)

@Serializable
data class AiToolDefinition(
    val name: String,
    val description: String,
    val parametersSchema: JsonObject,
)

data class AiMessage(
    val role: AiRole,
    val parts: List<AiContentPart>,
    val toolCalls: List<AiToolCall> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null,
) {
    constructor(role: AiRole, text: String) : this(
        role = role,
        parts = listOf(AiContentPart.Text(text)),
    )

    fun textContent(): String = parts.filterIsInstance<AiContentPart.Text>().joinToString("\n") { it.text }
}

enum class AiResponseFormat {
    TEXT,
    JSON_OBJECT,
}

data class AiRequest(
    val messages: List<AiMessage>,
    val modelId: String? = null,
    val temperature: Double? = null,
    val maxOutputTokens: Int? = null,
    val tools: List<AiToolDefinition> = emptyList(),
    val responseFormat: AiResponseFormat = AiResponseFormat.TEXT,
    val stream: Boolean = true,
)

data class AiUsage(
    val promptTokens: Int,
    val completionTokens: Int,
    val totalTokens: Int = promptTokens + completionTokens,
)

sealed interface AiError {
    val message: String
    val retryable: Boolean

    data class Network(override val message: String, val cause: Throwable? = null) : AiError {
        override val retryable: Boolean = true
    }

    data class Timeout(override val message: String) : AiError {
        override val retryable: Boolean = true
    }

    data class Auth(override val message: String, val statusCode: Int = 401) : AiError {
        override val retryable: Boolean = false
    }

    data class RateLimited(override val message: String, val retryAfterMs: Long? = null) : AiError {
        override val retryable: Boolean = true
    }

    data class ServerError(override val message: String, val statusCode: Int) : AiError {
        override val retryable: Boolean = statusCode in 500..599
    }

    data class BadRequest(override val message: String, val statusCode: Int = 400) : AiError {
        override val retryable: Boolean = false
    }

    data class Cancelled(override val message: String = "Request cancelled") : AiError {
        override val retryable: Boolean = false
    }

    data class Unsupported(override val message: String) : AiError {
        override val retryable: Boolean = false
    }

    data class SecurityBlocked(override val message: String) : AiError {
        override val retryable: Boolean = false
    }
}

sealed interface AiEvent {
    data class Started(
        val badge: AiPrivacyBadge,
        val modelId: String,
        val degradedFeatures: List<String> = emptyList(),
    ) : AiEvent

    data class TextDelta(val text: String) : AiEvent
    data class ThinkingDelta(val text: String) : AiEvent
    data class ToolCall(val toolCall: AiToolCall) : AiEvent
    data class Usage(val usage: AiUsage) : AiEvent
    data class Completed(val finishReason: String? = null) : AiEvent
    data class Error(val error: AiError) : AiEvent
}
