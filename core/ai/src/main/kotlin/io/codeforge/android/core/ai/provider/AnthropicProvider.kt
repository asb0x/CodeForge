package io.codeforge.android.core.ai.provider

import io.codeforge.android.core.ai.model.AiCapabilities
import io.codeforge.android.core.ai.model.AiContentPart
import io.codeforge.android.core.ai.model.AiError
import io.codeforge.android.core.ai.model.AiEvent
import io.codeforge.android.core.ai.model.AiModelInfo
import io.codeforge.android.core.ai.model.AiProvider
import io.codeforge.android.core.ai.model.AiProviderConfig
import io.codeforge.android.core.ai.model.AiProviderType
import io.codeforge.android.core.ai.model.AiRequest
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
 * Adapter for Anthropic Messages API (`/v1/messages`).
 */
class AnthropicProvider(
    override val config: AiProviderConfig,
    private val httpClient: OkHttpClient,
    private val keyVault: AiApiKeyVault,
    private val dispatchers: CodeForgeDispatchers,
    private val retryPolicy: RetryPolicy = RetryPolicy(),
) : AiProvider {

    override fun capabilities(): AiCapabilities = AiCapabilities(
        streaming = true,
        toolCalling = true,
        vision = true,
        structuredOutput = false,
        maxContextTokens = 200_000,
        supportsEmbeddings = false,
    )

    override suspend fun listModels(): AppResult<List<AiModelInfo>> {
        val baseUrl = ProviderSupport.validateEndpoint(config).getOrElse {
            return AppResult.Error(it.message ?: "Invalid endpoint", it)
        }
        val apiKey = ProviderSupport.requireApiKeyIfCloud(config, keyVault.getKey(config.id)).getOrElse {
            return AppResult.Error(ProviderSupport.toAiError(it).message, it)
        }
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/v1/models")
            .get()
            .apply {
                if (!apiKey.isNullOrBlank()) header("x-api-key", apiKey)
                header("anthropic-version", ANTHROPIC_VERSION)
                applyCustomHeaders(config.customHeaders)
            }
            .build()

        val res = StreamingHttpExecutor.executeUnary(
            client = httpClient,
            request = req,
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
                    val obj = el.jsonObject
                    val id = obj["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    val display = obj["display_name"]?.jsonPrimitive?.content ?: id
                    AiModelInfo(
                        id = id,
                        displayName = display,
                        providerType = AiProviderType.ANTHROPIC,
                        contextWindowTokens = 200_000,
                        supportsToolCalling = true,
                        supportsVision = true,
                    )
                }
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

        val adapted = ProviderSupport.prepareRequest(request, capabilities())
        val effective = adapted.request
        val modelId = effective.modelId?.takeIf { it.isNotBlank() } ?: config.defaultModelId

        emit(
            AiEvent.Started(
                badge = config.privacyBadge(),
                modelId = modelId,
                degradedFeatures = adapted.degradedFeatures,
            ),
        )

        val payload = buildPayload(effective, modelId)
        val httpReq = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/v1/messages")
            .post(payload.toString().toRequestBody(ProviderSupport.mediaTypeJson))
            .apply {
                if (!apiKey.isNullOrBlank()) header("x-api-key", apiKey)
                header("anthropic-version", ANTHROPIC_VERSION)
                applyCustomHeaders(config.customHeaders)
            }
            .build()

        val activeBlocks = mutableMapOf<Int, BlockBuffer>()
        var inputTokens = 0
        var outputTokens = 0
        var stopReason: String? = null
        val assistantText = StringBuilder()

        try {
            StreamingHttpExecutor.streamFrames(
                client = httpClient,
                request = httpReq,
                protocol = StreamProtocol.SSE,
                dispatchers = dispatchers,
                timeoutSeconds = config.requestTimeoutSeconds,
                retryPolicy = retryPolicy,
                parseErrorBody = { _, body -> ProviderSupport.extractStandardErrorMessage(body) },
            ).collect { frame ->
                val obj = runCatching { ProviderSupport.json.parseToJsonElement(frame.data).jsonObject }
                    .getOrNull() ?: return@collect
                val eventType = frame.event ?: obj["type"]?.jsonPrimitive?.content ?: return@collect

                when (eventType) {
                    "message_start" -> {
                        val usage = (obj["message"] as? JsonObject)?.get("usage") as? JsonObject
                        inputTokens = usage?.get("input_tokens")?.jsonPrimitive?.intOrNull ?: inputTokens
                    }
                    "content_block_start" -> {
                        val idx = obj["index"]?.jsonPrimitive?.intOrNull ?: 0
                        val cb = obj["content_block"] as? JsonObject ?: return@collect
                        val cbType = cb["type"]?.jsonPrimitive?.content.orEmpty()
                        if (cbType == "tool_use") {
                            activeBlocks[idx] = BlockBuffer(
                                type = cbType,
                                id = cb["id"]?.jsonPrimitive?.content.orEmpty(),
                                name = cb["name"]?.jsonPrimitive?.content.orEmpty(),
                            )
                        } else {
                            activeBlocks[idx] = BlockBuffer(type = cbType)
                        }
                    }
                    "content_block_delta" -> {
                        val idx = obj["index"]?.jsonPrimitive?.intOrNull ?: 0
                        val delta = obj["delta"] as? JsonObject ?: return@collect
                        when (delta["type"]?.jsonPrimitive?.content) {
                            "text_delta" -> {
                                val text = delta["text"]?.jsonPrimitive?.content.orEmpty()
                                if (text.isNotEmpty()) {
                                    assistantText.append(text)
                                    emit(AiEvent.TextDelta(text))
                                }
                            }
                            "thinking_delta" -> {
                                val thinking = delta["thinking"]?.jsonPrimitive?.content.orEmpty()
                                if (thinking.isNotEmpty()) emit(AiEvent.ThinkingDelta(thinking))
                            }
                            "input_json_delta" -> {
                                val partial = delta["partial_json"]?.jsonPrimitive?.content.orEmpty()
                                activeBlocks[idx]?.inputJson?.append(partial)
                            }
                        }
                    }
                    "content_block_stop" -> {
                        val idx = obj["index"]?.jsonPrimitive?.intOrNull ?: 0
                        val block = activeBlocks.remove(idx)
                        if (block != null && block.type == "tool_use" && block.name.isNotBlank()) {
                            val call = AiToolCall(
                                id = block.id.ifBlank { "tool_$idx" },
                                name = block.name,
                                argumentsJson = ProviderSupport.parseJsonObjectOrEmpty(block.inputJson.toString()),
                            )
                            ProviderSupport.emitValidatedToolCall(this, call, request.tools)
                        }
                    }
                    "message_delta" -> {
                        val delta = obj["delta"] as? JsonObject
                        delta?.get("stop_reason")?.jsonPrimitive?.content?.let { stopReason = it }
                        val usage = obj["usage"] as? JsonObject
                        outputTokens = usage?.get("output_tokens")?.jsonPrimitive?.intOrNull ?: outputTokens
                    }
                    "error" -> {
                        val errObj = obj["error"] as? JsonObject
                        val msg = errObj?.get("message")?.jsonPrimitive?.content ?: "Anthropic stream error"
                        emit(AiEvent.Error(AiError.ServerError(msg, 500)))
                    }
                }
            }

            if (inputTokens > 0 || outputTokens > 0) {
                emit(AiEvent.Usage(AiUsage(inputTokens, outputTokens)))
            }
            ProviderSupport.emitFallbackToolIfNeeded(this, adapted, assistantText.toString(), request.tools)
            emit(AiEvent.Completed(stopReason))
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

    private fun buildPayload(request: AiRequest, modelId: String): JsonObject = buildJsonObject {
        put("model", modelId)
        put("stream", true)
        put("max_tokens", request.maxOutputTokens ?: config.maxOutputTokens)
        put("temperature", request.temperature ?: config.temperature)

        val systemText = request.messages
            .filter { it.role == AiRole.SYSTEM }
            .joinToString("\n\n") { it.textContent() }
            .trim()
        if (systemText.isNotEmpty()) {
            put("system", systemText)
        }

        put(
            "messages",
            buildJsonArray {
                request.messages.filter { it.role != AiRole.SYSTEM }.forEach { msg ->
                    add(
                        buildJsonObject {
                            val role = if (msg.role == AiRole.ASSISTANT) "assistant" else "user"
                            put("role", role)
                            put(
                                "content",
                                buildJsonArray {
                                    if (msg.role == AiRole.TOOL && !msg.toolCallId.isNullOrBlank()) {
                                        add(
                                            buildJsonObject {
                                                put("type", "tool_result")
                                                put("tool_use_id", msg.toolCallId)
                                                put("content", msg.textContent())
                                            },
                                        )
                                    } else {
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
                                                        put("type", "image")
                                                        put(
                                                            "source",
                                                            buildJsonObject {
                                                                put("type", "base64")
                                                                put("media_type", part.mimeType)
                                                                put("data", part.base64Data)
                                                            },
                                                        )
                                                    },
                                                )
                                            }
                                        }
                                        msg.toolCalls.forEach { tc ->
                                            add(
                                                buildJsonObject {
                                                    put("type", "tool_use")
                                                    put("id", tc.id)
                                                    put("name", tc.name)
                                                    put("input", tc.argumentsJson)
                                                },
                                            )
                                        }
                                    }
                                },
                            )
                        },
                    )
                }
            },
        )

        if (request.tools.isNotEmpty()) {
            put(
                "tools",
                buildJsonArray {
                    request.tools.forEach { t ->
                        add(
                            buildJsonObject {
                                put("name", t.name)
                                put("description", t.description)
                                put("input_schema", t.parametersSchema)
                            },
                        )
                    }
                },
            )
        }
    }

    private class BlockBuffer(
        val type: String,
        val id: String = "",
        val name: String = "",
        val inputJson: StringBuilder = StringBuilder(),
    )

    companion object {
        private const val ANTHROPIC_VERSION = "2023-06-01"
    }
}
