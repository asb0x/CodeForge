package io.codeforge.android.core.ai.provider

import io.codeforge.android.core.ai.model.AiCapabilities
import io.codeforge.android.core.ai.model.AiError
import io.codeforge.android.core.ai.model.AiEvent
import io.codeforge.android.core.ai.model.AiProviderConfig
import io.codeforge.android.core.ai.model.AiProviderMode
import io.codeforge.android.core.ai.model.AiRequest
import io.codeforge.android.core.ai.model.AiToolCall
import io.codeforge.android.core.ai.model.AiToolDefinition
import io.codeforge.android.core.ai.network.AdaptedAiRequest
import io.codeforge.android.core.ai.network.AiErrorException
import io.codeforge.android.core.ai.network.CapabilityAdapter
import io.codeforge.android.core.ai.security.EndpointSecurityPolicy
import io.codeforge.android.core.ai.security.EndpointValidation
import io.codeforge.android.core.ai.security.SecretRedactor
import io.codeforge.android.core.ai.security.ToolCallValidator
import io.codeforge.android.core.common.AppResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request

internal object ProviderSupport {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val mediaTypeJson = "application/json; charset=utf-8".toMediaType()

    fun validateEndpoint(config: AiProviderConfig): Result<String> =
        when (val res = EndpointSecurityPolicy.validate(config.endpoint, config.mode)) {
            is EndpointValidation.Allowed -> Result.success(res.normalizedUrl)
            is EndpointValidation.Rejected -> Result.failure(AiErrorException(AiError.SecurityBlocked(res.reason)))
        }

    fun requireApiKeyIfCloud(config: AiProviderConfig, apiKey: String?): Result<String?> {
        val clean = apiKey?.trim()?.takeIf { it.isNotEmpty() }
        if (config.mode == AiProviderMode.CLOUD && clean == null) {
            return Result.failure(
                AiErrorException(AiError.Auth("API key not configured for ${config.name}")),
            )
        }
        return Result.success(clean)
    }

    fun Request.Builder.applyCustomHeaders(headers: Map<String, String>): Request.Builder = apply {
        for ((k, v) in headers) {
            val cleanKey = k.trim()
            if (cleanKey.isNotEmpty() && !cleanKey.equals("host", ignoreCase = true)) {
                header(cleanKey, v)
            }
        }
    }

    suspend fun emitValidatedToolCall(
        collector: FlowCollector<AiEvent>,
        call: AiToolCall,
        allowedTools: List<AiToolDefinition>,
    ) {
        when (val valid = ToolCallValidator.validate(call, allowedTools)) {
            is AppResult.Success -> collector.emit(AiEvent.ToolCall(valid.value))
            is AppResult.Error -> collector.emit(AiEvent.Error(AiError.SecurityBlocked(valid.message)))
        }
    }

    suspend fun emitFallbackToolIfNeeded(
        collector: FlowCollector<AiEvent>,
        adapted: AdaptedAiRequest,
        fullAssistantText: String,
        originalTools: List<AiToolDefinition>,
    ) {
        if (!adapted.usedJsonToolFallback || originalTools.isEmpty()) return
        val fallbackCall = CapabilityAdapter.parseFallbackToolCall(fullAssistantText, originalTools) ?: return
        collector.emit(AiEvent.ToolCall(fallbackCall))
    }

    fun parseJsonObjectOrEmpty(raw: String): JsonObject =
        runCatching { json.parseToJsonElement(raw).jsonObject }.getOrDefault(JsonObject(emptyMap()))

    fun extractStandardErrorMessage(body: String): String {
        val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
        val nested = (obj?.get("error") as? JsonObject)?.get("message")?.jsonPrimitive?.content
        val direct = obj?.get("message")?.jsonPrimitive?.content
        return SecretRedactor.redactText(nested ?: direct ?: body.take(300))
    }

    fun toAiError(throwable: Throwable): AiError = when (throwable) {
        is CancellationException -> throw throwable
        is AiErrorException -> throwable.aiError
        else -> AiError.Network(SecretRedactor.redactText(throwable.message ?: "Provider request failed"), throwable)
    }

    fun prepareRequest(request: AiRequest, capabilities: AiCapabilities): AdaptedAiRequest =
        CapabilityAdapter.adapt(request, capabilities)
}
