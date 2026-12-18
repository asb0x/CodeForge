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
import io.codeforge.android.core.ai.model.AiResponseFormat
import io.codeforge.android.core.ai.model.AiRole
import io.codeforge.android.core.ai.model.AiToolCall
import io.codeforge.android.core.ai.model.AiUsage
import io.codeforge.android.core.ai.network.AiErrorException
import io.codeforge.android.core.ai.network.RetryPolicy
import io.codeforge.android.core.ai.network.StreamProtocol
import io.codeforge.android.core.ai.network.StreamingHttpExecutor
import io.codeforge.android.core.ai.provider.ProviderSupport.applyCustomHeaders
import io.codeforge.android.core.common.AppResult
import io.codeforge.android.core.common.CodeForgeDispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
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
import java.util.UUID

/**
 * Adapter for Ollama REST API (`/api/chat` NDJSON streaming + `/api/tags`).
 */
class OllamaProvider(
    override val config: AiProviderConfig,
    private val httpClient: OkHttpClient,
    private val dispatchers: CodeForgeDispatchers,
    private val retryPolicy: RetryPolicy = RetryPolicy(),
) : AiProvider {

    override fun capabilities(): AiCapabilities {
        val modelLower = config.defaultModelId.lowercase()
        val supportsTools = "qwen" in modelLower || "llama3" in modelLower || "mistral" in modelLower || "deepseek" in modelLower
        val supportsVision = "llava" in modelLower || "vision" in modelLower || "vl" in modelLower
        return AiCapabilities(
            streaming = true,
            toolCalling = supportsTools,
            vision = supportsVision,
            structuredOutput = true,
            maxContextTokens = 32_768,
            supportsEmbeddings = true,
        )
    }

    override suspend fun listModels(): AppResult<List<AiModelInfo>> {
        val baseUrl = ProviderSupport.validateEndpoint(config).getOrElse {
            return AppResult.Error(it.message ?: "Invalid endpoint", it)
        }
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/tags")
            .get()
            .applyCustomHeaders(config.customHeaders)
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
                val arr = runCatching {
                    ProviderSupport.json.parseToJsonElement(body).jsonObject["models"]?.jsonArray.orEmpty()
                }.getOrDefault(emptyList())
                val models = arr.mapNotNull { el ->
                    val obj = el.jsonObject
                    val name = obj["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    val paramSize = (obj["details"] as? JsonObject)?.get("parameter_size")?.jsonPrimitive?.content
                    AiModelInfo(
                        id = name,
                        displayName = name,
                        providerType = AiProviderType.OLLAMA,
                        contextWindowTokens = 32_768,
                        supportsToolCalling = capabilities().toolCalling,
                        supportsVision = "llava" in name.lowercase() || "vision" in name.lowercase(),
                        estimatedParamBillions = parseParamBillions(paramSize ?: name),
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
            .url("${baseUrl.trimEnd('/')}/api/chat")
            .post(payload.toString().toRequestBody(ProviderSupport.mediaTypeJson))
            .applyCustomHeaders(config.customHeaders)
            .build()

        val assistantText = StringBuilder()
        var doneReason: String? = null

        try {
            StreamingHttpExecutor.streamFrames(
                client = httpClient,
                request = httpReq,
                protocol = StreamProtocol.NDJSON,
                dispatchers = dispatchers,
                timeoutSeconds = config.requestTimeoutSeconds,
                retryPolicy = retryPolicy,
                parseErrorBody = { _, body -> ProviderSupport.extractStandardErrorMessage(body) },
            ).collect { frame ->
                val obj = runCatching { ProviderSupport.json.parseToJsonElement(frame.data).jsonObject }
                    .getOrNull() ?: return@collect

                obj["error"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { errMsg ->
                    emit(AiEvent.Error(AiError.ServerError(errMsg, 500)))
                    return@collect
                }

                val msg = obj["message"] as? JsonObject
                msg?.get("thinking")?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() }?.let {
                    emit(AiEvent.ThinkingDelta(it))
                }
                msg?.get("content")?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() }?.let { text ->
                    assistantText.append(text)
                    emit(AiEvent.TextDelta(text))
                }
                (msg?.get("tool_calls") as? JsonArray)?.forEach { tcEl ->
                    val fn = (tcEl.jsonObject["function"] as? JsonObject) ?: return@forEach
                    val name = fn["name"]?.jsonPrimitive?.content.orEmpty()
                    if (name.isNotBlank()) {
                        val args = (fn["arguments"] as? JsonObject) ?: JsonObject(emptyMap())
                        val call = AiToolCall(
                            id = "ollama_${UUID.randomUUID().toString().take(8)}",
                            name = name,
                            argumentsJson = args,
                        )
                        ProviderSupport.emitValidatedToolCall(this, call, request.tools)
                    }
                }

                val isDone = obj["done"]?.jsonPrimitive?.booleanOrNull ?: false
                if (isDone) {
                    doneReason = obj["done_reason"]?.jsonPrimitive?.content
                    val prompt = obj["prompt_eval_count"]?.jsonPrimitive?.intOrNull ?: 0
                    val completion = obj["eval_count"]?.jsonPrimitive?.intOrNull ?: 0
                    if (prompt > 0 || completion > 0) {
                        emit(AiEvent.Usage(AiUsage(prompt, completion)))
                    }
                }
            }

            ProviderSupport.emitFallbackToolIfNeeded(this, adapted, assistantText.toString(), request.tools)
            emit(AiEvent.Completed(doneReason))
        } catch (ce: CancellationException) {
            throw ce
        } catch (ae: AiErrorException) {
            emit(AiEvent.Error(ae.aiError))
        } catch (t: Throwable) {
            emit(AiEvent.Error(ProviderSupport.toAiError(t)))
        }
    }

    override suspend fun testConnection(): AppResult<String> = when (val res = listModels()) {
        is AppResult.Success -> AppResult.Success("Connected (${res.value.size} local Ollama models)")
        is AppResult.Error -> res
    }

    private fun buildPayload(request: AiRequest, modelId: String): JsonObject = buildJsonObject {
        put("model", modelId)
        put("stream", true)
        if (request.responseFormat == AiResponseFormat.JSON_OBJECT) {
            put("format", "json")
        }
        put(
            "options",
            buildJsonObject {
                put("temperature", request.temperature ?: config.temperature)
                put("num_predict", request.maxOutputTokens ?: config.maxOutputTokens)
            },
        )
        put(
            "messages",
            buildJsonArray {
                request.messages.forEach { msg ->
                    add(
                        buildJsonObject {
                            put(
                                "role",
                                when (msg.role) {
                                    AiRole.SYSTEM -> "system"
                                    AiRole.USER -> "user"
                                    AiRole.ASSISTANT -> "assistant"
                                    AiRole.TOOL -> "tool"
                                },
                            )
                            put("content", msg.textContent())
                            val images = msg.parts.filterIsInstance<AiContentPart.ImageBase64>()
                            if (images.isNotEmpty()) {
                                put(
                                    "images",
                                    buildJsonArray {
                                        images.forEach { img -> add(kotlinx.serialization.json.JsonPrimitive(img.base64Data)) }
                                    },
                                )
                            }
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
                                put("type", "function")
                                put(
                                    "function",
                                    buildJsonObject {
                                        put("name", t.name)
                                        put("description", t.description)
                                        put("parameters", t.parametersSchema)
                                    },
                                )
                            },
                        )
                    }
                },
            )
        }
    }

    companion object {
        private val paramRegex = Regex("""(\d+(?:\.\d+)?)\s*[bB]\b""")

        fun parseParamBillions(label: String): Double? =
            paramRegex.find(label)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
    }
}
