package io.codeforge.android.core.ai.provider

import io.codeforge.android.core.ai.model.AiCapabilities
import io.codeforge.android.core.ai.model.AiContentPart
import io.codeforge.android.core.ai.model.AiError
import io.codeforge.android.core.ai.model.AiEvent
import io.codeforge.android.core.ai.model.AiMessage
import io.codeforge.android.core.ai.model.AiModelInfo
import io.codeforge.android.core.ai.model.AiProvider
import io.codeforge.android.core.ai.model.AiProviderConfig
import io.codeforge.android.core.ai.model.AiProviderMode
import io.codeforge.android.core.ai.model.AiProviderType
import io.codeforge.android.core.ai.model.AiRequest
import io.codeforge.android.core.ai.model.AiResponseFormat
import io.codeforge.android.core.ai.model.AiRole
import io.codeforge.android.core.ai.model.AiToolCall
import io.codeforge.android.core.ai.model.AiUsage
import io.codeforge.android.core.ai.network.AiErrorException
import io.codeforge.android.core.ai.network.RetryPolicy
import io.codeforge.android.core.ai.network.StreamProtocol
import io.codeforge.android.core.ai.network.StreamingHttpExecutor
import io.codeforge.android.core.ai.provider.ProviderSupport.applyCustomHeaders
import io.codeforge.android.core.ai.security.AiApiKeyVault
import io.codeforge.android.core.common.AppResult
import io.codeforge.android.core.common.CodeForgeDispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Adapter for OpenAI-compatible APIs: OpenAI, OpenRouter, custom proxies, LM Studio,
 * llama.cpp server, and vLLM.
 */
class OpenAiCompatibleProvider(
    override val config: AiProviderConfig,
    private val httpClient: OkHttpClient,
    private val keyVault: AiApiKeyVault,
    private val dispatchers: CodeForgeDispatchers,
    private val retryPolicy: RetryPolicy = RetryPolicy(),
) : AiProvider {

    override fun capabilities(): AiCapabilities {
        val modelLower = config.defaultModelId.lowercase()
        val isLocal = config.mode == AiProviderMode.LOCAL_NETWORK
        return AiCapabilities(
            streaming = true,
            toolCalling = !isLocal || "instruct" in modelLower || "qwen" in modelLower || "llama-3" in modelLower || "gpt" in modelLower,
            vision = "4o" in modelLower || "vision" in modelLower || "vl" in modelLower || "claude" in modelLower || "gemini" in modelLower,
            structuredOutput = true,
            maxContextTokens = when {
                "gpt-4o" in modelLower || "gpt-4.1" in modelLower -> 128_000
                "o1" in modelLower || "o3" in modelLower || "o4" in modelLower -> 128_000
                isLocal -> 16_384
                else -> 32_768
            },
            supportsEmbeddings = config.supportsEmbeddings,
        )
    }

    override suspend fun listModels(): AppResult<List<AiModelInfo>> {
        val baseUrl = ProviderSupport.validateEndpoint(config).getOrElse {
            return AppResult.Error(it.message ?: "Invalid endpoint", it)
        }
        val apiKey = keyVault.getKey(config.id)
        if (config.mode == AiProviderMode.CLOUD && apiKey.isNullOrBlank()) {
            return AppResult.Error("API key not configured for ${config.name}")
        }

        val reqBuilder = Request.Builder()
            .url(buildApiUrl(baseUrl, "models"))
            .get()
            .applyCustomHeaders(config.customHeaders)
        if (!apiKey.isNullOrBlank()) {
            reqBuilder.header("Authorization", "Bearer $apiKey")
        }

        val res = StreamingHttpExecutor.executeUnary(
            client = httpClient,
            request = reqBuilder.build(),
            dispatchers = dispatchers,
            timeoutSeconds = config.requestTimeoutSeconds,
            retryPolicy = retryPolicy,
        )
        return res.fold(
            onSuccess = { body ->
                val data = runCatching {
                    ProviderSupport.json.parseToJsonElement(body).jsonObject["data"]?.jsonArray.orEmpty()
                }.getOrDefault(emptyList())
                val models = data.mapNotNull { el ->
                    val id = el.jsonObject["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    AiModelInfo(
                        id = id,
                        displayName = id,
                        providerType = AiProviderType.OPENAI_COMPATIBLE,
                        supportsToolCalling = capabilities().toolCalling,
                        supportsVision = "vision" in id.lowercase() || "4o" in id.lowercase(),
                    )
                }.sortedBy { it.id }
                AppResult.Success(models)
            },
            onFailure = { err ->
                AppResult.Error(ProviderSupport.toAiError(err).message, err)
            },
        )
    }

    override fun chat(request: AiRequest): Flow<AiEvent> = flow {
        val baseUrl = ProviderSupport.validateEndpoint(config).getOrElse { err ->
            emit(AiEvent.Error(ProviderSupport.toAiError(err)))
            return@flow
        }
        val apiKey = ProviderSupport.requireApiKeyIfCloud(config, keyVault.getKey(config.id)).getOrElse { err ->
            emit(AiEvent.Error(ProviderSupport.toAiError(err)))
            return@flow
        }

        val caps = capabilities()
        val adapted = ProviderSupport.prepareRequest(request, caps)
        val effectiveRequest = adapted.request
        val modelId = effectiveRequest.modelId?.takeIf { it.isNotBlank() } ?: config.defaultModelId

        emit(
            AiEvent.Started(
                badge = config.privacyBadge(),
                modelId = modelId,
                degradedFeatures = adapted.degradedFeatures,
            ),
        )

        val payload = buildChatPayload(effectiveRequest, modelId)
        val httpReqBuilder = Request.Builder()
            .url(buildApiUrl(baseUrl, "chat/completions"))
            .post(payload.toString().toRequestBody(ProviderSupport.mediaTypeJson))
            .applyCustomHeaders(config.customHeaders)
        if (!apiKey.isNullOrBlank()) {
            httpReqBuilder.header("Authorization", "Bearer $apiKey")
        }

        val assistantText = StringBuilder()

        try {
            if (effectiveRequest.stream) {
                val toolAccumulators = linkedMapOf<Int, MutableToolCallBuffer>()
                var finishReason: String? = null

                StreamingHttpExecutor.streamFrames(
                    client = httpClient,
                    request = httpReqBuilder.build(),
                    protocol = StreamProtocol.SSE,
                    dispatchers = dispatchers,
                    timeoutSeconds = config.requestTimeoutSeconds,
                    retryPolicy = retryPolicy,
                    parseErrorBody = { _, body -> ProviderSupport.extractStandardErrorMessage(body) },
                ).collect { frame ->
                    val root = runCatching { ProviderSupport.json.parseToJsonElement(frame.data).jsonObject }
                        .getOrNull() ?: return@collect

                    // Usage block (when provided in final chunk)
                    (root["usage"] as? JsonObject)?.let { u ->
                        val prompt = u["prompt_tokens"]?.jsonPrimitive?.intOrNull ?: 0
                        val completion = u["completion_tokens"]?.jsonPrimitive?.intOrNull ?: 0
                        val total = u["total_tokens"]?.jsonPrimitive?.intOrNull ?: (prompt + completion)
                        emit(AiEvent.Usage(AiUsage(prompt, completion, total)))
                    }

                    val choice = (root["choices"] as? JsonArray)?.firstOrNull()?.jsonObject ?: return@collect
                    choice["finish_reason"]?.jsonPrimitive?.content?.takeIf { it != "null" }?.let {
                        finishReason = it
                    }
                    val delta = choice["delta"] as? JsonObject ?: return@collect

                    delta["reasoning_content"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() }?.let {
                        emit(AiEvent.ThinkingDelta(it))
                    }
                    delta["content"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() }?.let { text ->
                        assistantText.append(text)
                        emit(AiEvent.TextDelta(text))
                    }

                    (delta["tool_calls"] as? JsonArray)?.forEach { tcEl ->
                        val tcObj = tcEl.jsonObject
                        val idx = tcObj["index"]?.jsonPrimitive?.intOrNull ?: 0
                        val acc = toolAccumulators.getOrPut(idx) { MutableToolCallBuffer() }
                        tcObj["id"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { acc.id = it }
                        val fn = tcObj["function"] as? JsonObject
                        fn?.get("name")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { acc.name = it }
                        fn?.get("arguments")?.jsonPrimitive?.content?.let { acc.args.append(it) }
                    }
                }

                for (acc in toolAccumulators.values) {
                    if (acc.name.isNotBlank()) {
                        val call = AiToolCall(
                            id = acc.id.ifBlank { "call_${acc.name}" },
                            name = acc.name,
                            argumentsJson = ProviderSupport.parseJsonObjectOrEmpty(acc.args.toString()),
                        )
                        ProviderSupport.emitValidatedToolCall(this, call, request.tools)
                    }
                }
                ProviderSupport.emitFallbackToolIfNeeded(this, adapted, assistantText.toString(), request.tools)
                emit(AiEvent.Completed(finishReason))
            } else {
                val body = StreamingHttpExecutor.executeUnary(
                    client = httpClient,
                    request = httpReqBuilder.build(),
                    dispatchers = dispatchers,
                    timeoutSeconds = config.requestTimeoutSeconds,
                    retryPolicy = retryPolicy,
                ).getOrThrow()

                val root = ProviderSupport.json.parseToJsonElement(body).jsonObject
                val choice = (root["choices"] as? JsonArray)?.firstOrNull()?.jsonObject
                val message = choice?.get("message") as? JsonObject
                val content = message?.get("content")?.jsonPrimitive?.content.orEmpty()
                if (content.isNotEmpty()) {
                    assistantText.append(content)
                    emit(AiEvent.TextDelta(content))
                }
                (message?.get("tool_calls") as? JsonArray)?.forEach { tcEl ->
                    val tcObj = tcEl.jsonObject
                    val fn = tcObj["function"] as? JsonObject
                    val name = fn?.get("name")?.jsonPrimitive?.content.orEmpty()
                    if (name.isNotBlank()) {
                        val call = AiToolCall(
                            id = tcObj["id"]?.jsonPrimitive?.content ?: "call_$name",
                            name = name,
                            argumentsJson = ProviderSupport.parseJsonObjectOrEmpty(
                                fn?.get("arguments")?.jsonPrimitive?.content.orEmpty(),
                            ),
                        )
                        ProviderSupport.emitValidatedToolCall(this, call, request.tools)
                    }
                }
                (root["usage"] as? JsonObject)?.let { u ->
                    emit(
                        AiEvent.Usage(
                            AiUsage(
                                promptTokens = u["prompt_tokens"]?.jsonPrimitive?.intOrNull ?: 0,
                                completionTokens = u["completion_tokens"]?.jsonPrimitive?.intOrNull ?: 0,
                                totalTokens = u["total_tokens"]?.jsonPrimitive?.intOrNull ?: 0,
                            ),
                        ),
                    )
                }
                ProviderSupport.emitFallbackToolIfNeeded(this, adapted, assistantText.toString(), request.tools)
                emit(AiEvent.Completed(choice?.get("finish_reason")?.jsonPrimitive?.content))
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ae: AiErrorException) {
            emit(AiEvent.Error(ae.aiError))
        } catch (t: Throwable) {
            emit(AiEvent.Error(ProviderSupport.toAiError(t)))
        }
    }

    override suspend fun testConnection(): AppResult<String> = when (val res = listModels()) {
        is AppResult.Success -> AppResult.Success("Connected (${res.value.size} models available)")
        is AppResult.Error -> res
    }

    private fun buildApiUrl(baseUrl: String, path: String): String {
        val cleanBase = baseUrl.trimEnd('/')
        return if (cleanBase.endsWith("/v1")) {
            "$cleanBase/$path"
        } else {
            "$cleanBase/v1/$path"
        }
    }

    private fun buildChatPayload(request: AiRequest, modelId: String): JsonObject = buildJsonObject {
        put("model", modelId)
        put("stream", request.stream)
        put("temperature", request.temperature ?: config.temperature)
        put("max_tokens", request.maxOutputTokens ?: config.maxOutputTokens)
        if (request.stream) {
            put(
                "stream_options",
                buildJsonObject { put("include_usage", true) },
            )
        }
        if (request.responseFormat == AiResponseFormat.JSON_OBJECT) {
            put(
                "response_format",
                buildJsonObject { put("type", "json_object") },
            )
        }
        put(
            "messages",
            buildJsonArray {
                request.messages.forEach { msg -> add(encodeMessage(msg)) }
            },
        )
        if (request.tools.isNotEmpty()) {
            put(
                "tools",
                buildJsonArray {
                    request.tools.forEach { tool ->
                        add(
                            buildJsonObject {
                                put("type", "function")
                                put(
                                    "function",
                                    buildJsonObject {
                                        put("name", tool.name)
                                        put("description", tool.description)
                                        put("parameters", tool.parametersSchema)
                                    },
                                )
                            },
                        )
                    }
                },
            )
        }
    }

    private fun encodeMessage(msg: AiMessage): JsonObject = buildJsonObject {
        val roleStr = when (msg.role) {
            AiRole.SYSTEM -> "system"
            AiRole.USER -> "user"
            AiRole.ASSISTANT -> "assistant"
            AiRole.TOOL -> "tool"
        }
        put("role", roleStr)
        if (msg.role == AiRole.TOOL && !msg.toolCallId.isNullOrBlank()) {
            put("tool_call_id", msg.toolCallId)
        }
        val hasImages = msg.parts.any { it is AiContentPart.ImageBase64 }
        if (hasImages) {
            put(
                "content",
                buildJsonArray {
                    msg.parts.forEach { part ->
                        when (part) {
                            is AiContentPart.Text -> add(
                                buildJsonObject {
                                    put("type", "text")
                                    put("text", part.text)
                                },
                            )
                            is AiContentPart.ImageBase64 -> add(
                                buildJsonObject {
                                    put("type", "image_url")
                                    put(
                                        "image_url",
                                        buildJsonObject {
                                            put("url", "data:${part.mimeType};base64,${part.base64Data}")
                                        },
                                    )
                                },
                            )
                        }
                    }
                },
            )
        } else {
            put("content", msg.textContent())
        }
        if (msg.toolCalls.isNotEmpty()) {
            put(
                "tool_calls",
                buildJsonArray {
                    msg.toolCalls.forEach { tc ->
                        add(
                            buildJsonObject {
                                put("id", tc.id)
                                put("type", "function")
                                put(
                                    "function",
                                    buildJsonObject {
                                        put("name", tc.name)
                                        put("arguments", tc.argumentsJson.toString())
                                    },
                                )
                            },
                        )
                    }
                },
            )
        }
    }

    private class MutableToolCallBuffer {
        var id: String = ""
        var name: String = ""
        val args: StringBuilder = StringBuilder()
    }
}
