package io.codeforge.android.core.ai.provider

import io.codeforge.android.core.ai.model.AiCapabilities
import io.codeforge.android.core.ai.model.AiContentPart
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
import java.util.UUID

/**
 * Adapter for Google Gemini Generative Language API (`v1beta`).
 * Sends the API key via `x-goog-api-key` header (never in URL query string).
 */
class GeminiProvider(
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
        structuredOutput = true,
        maxContextTokens = 1_000_000,
        supportsEmbeddings = config.supportsEmbeddings,
    )

    override suspend fun listModels(): AppResult<List<AiModelInfo>> {
        val baseUrl = ProviderSupport.validateEndpoint(config).getOrElse {
            return AppResult.Error(it.message ?: "Invalid endpoint", it)
        }
        val apiKey = ProviderSupport.requireApiKeyIfCloud(config, keyVault.getKey(config.id)).getOrElse {
            return AppResult.Error(ProviderSupport.toAiError(it).message, it)
        }

        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/v1beta/models")
            .get()
            .apply {
                if (!apiKey.isNullOrBlank()) header("x-goog-api-key", apiKey)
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
                val list = runCatching {
                    ProviderSupport.json.parseToJsonElement(body).jsonObject["models"]?.jsonArray.orEmpty()
                }.getOrDefault(emptyList())
                val models = list.mapNotNull { el ->
                    val obj = el.jsonObject
                    val rawName = obj["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    val id = rawName.removePrefix("models/")
                    val display = obj["displayName"]?.jsonPrimitive?.content ?: id
                    val ctx = obj["inputTokenLimit"]?.jsonPrimitive?.intOrNull ?: 128_000
                    AiModelInfo(
                        id = id,
                        displayName = display,
                        providerType = AiProviderType.GEMINI,
                        contextWindowTokens = ctx,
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
        val modelId = (effective.modelId?.takeIf { it.isNotBlank() } ?: config.defaultModelId).removePrefix("models/")

        emit(
            AiEvent.Started(
                badge = config.privacyBadge(),
                modelId = modelId,
                degradedFeatures = adapted.degradedFeatures,
            ),
        )

        val payload = buildPayload(effective)
        val endpointUrl = if (effective.stream) {
            "${baseUrl.trimEnd('/')}/v1beta/models/$modelId:streamGenerateContent?alt=sse"
        } else {
            "${baseUrl.trimEnd('/')}/v1beta/models/$modelId:generateContent"
        }

        val httpReq = Request.Builder()
            .url(endpointUrl)
            .post(payload.toString().toRequestBody(ProviderSupport.mediaTypeJson))
            .apply {
                if (!apiKey.isNullOrBlank()) header("x-goog-api-key", apiKey)
                applyCustomHeaders(config.customHeaders)
            }
            .build()

        val assistantText = StringBuilder()
        var finishReason: String? = null

        try {
            if (effective.stream) {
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
                    val candidate = (obj["candidates"] as? JsonArray)?.firstOrNull()?.jsonObject
                    candidate?.get("finishReason")?.jsonPrimitive?.content?.let { finishReason = it }
                    val parts = (candidate?.get("content") as? JsonObject)?.get("parts") as? JsonArray
                    parts?.forEach { partEl ->
                        val partObj = partEl.jsonObject
                        partObj["text"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() }?.let { text ->
                            assistantText.append(text)
                            emit(AiEvent.TextDelta(text))
                        }
                        (partObj["functionCall"] as? JsonObject)?.let { fn ->
                            val name = fn["name"]?.jsonPrimitive?.content.orEmpty()
                            if (name.isNotBlank()) {
                                val call = AiToolCall(
                                    id = "gem_${UUID.randomUUID().toString().take(8)}",
                                    name = name,
                                    argumentsJson = (fn["args"] as? JsonObject) ?: JsonObject(emptyMap()),
                                )
                                ProviderSupport.emitValidatedToolCall(this, call, request.tools)
                            }
                        }
                    }
                    (obj["usageMetadata"] as? JsonObject)?.let { u ->
                        val prompt = u["promptTokenCount"]?.jsonPrimitive?.intOrNull ?: 0
                        val cand = u["candidatesTokenCount"]?.jsonPrimitive?.intOrNull ?: 0
                        val total = u["totalTokenCount"]?.jsonPrimitive?.intOrNull ?: (prompt + cand)
                        emit(AiEvent.Usage(AiUsage(prompt, cand, total)))
                    }
                }
            } else {
                val body = StreamingHttpExecutor.executeUnary(
                    client = httpClient,
                    request = httpReq,
                    dispatchers = dispatchers,
                    timeoutSeconds = config.requestTimeoutSeconds,
                    retryPolicy = retryPolicy,
                ).getOrThrow()
                val obj = ProviderSupport.json.parseToJsonElement(body).jsonObject
                val candidate = (obj["candidates"] as? JsonArray)?.firstOrNull()?.jsonObject
                finishReason = candidate?.get("finishReason")?.jsonPrimitive?.content
                val parts = (candidate?.get("content") as? JsonObject)?.get("parts") as? JsonArray
                parts?.forEach { partEl ->
                    val partObj = partEl.jsonObject
                    partObj["text"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() }?.let { text ->
                        assistantText.append(text)
                        emit(AiEvent.TextDelta(text))
                    }
                }
            }

            ProviderSupport.emitFallbackToolIfNeeded(this, adapted, assistantText.toString(), request.tools)
            emit(AiEvent.Completed(finishReason))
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

    private fun buildPayload(request: AiRequest): JsonObject = buildJsonObject {
        val systemText = request.messages
            .filter { it.role == AiRole.SYSTEM }
            .joinToString("\n\n") { it.textContent() }
            .trim()
        if (systemText.isNotEmpty()) {
            put(
                "systemInstruction",
                buildJsonObject {
                    put(
                        "parts",
                        buildJsonArray {
                            add(buildJsonObject { put("text", systemText) })
                        },
                    )
                },
            )
        }

        put(
            "contents",
            buildJsonArray {
                request.messages.filter { it.role != AiRole.SYSTEM }.forEach { msg ->
                    add(
                        buildJsonObject {
                            val role = if (msg.role == AiRole.ASSISTANT) "model" else "user"
                            put("role", role)
                            put(
                                "parts",
                                buildJsonArray {
                                    if (msg.role == AiRole.TOOL && !msg.toolName.isNullOrBlank()) {
                                        add(
                                            buildJsonObject {
                                                put(
                                                    "functionResponse",
                                                    buildJsonObject {
                                                        put("name", msg.toolName)
                                                        put(
                                                            "response",
                                                            buildJsonObject {
                                                                put("result", msg.textContent())
                                                            },
                                                        )
                                                    },
                                                )
                                            },
                                        )
                                    } else {
                                        msg.parts.forEach { part ->
                                            when (part) {
                                                is AiContentPart.Text -> add(
                                                    buildJsonObject { put("text", part.text) },
                                                )
                                                is AiContentPart.ImageBase64 -> add(
                                                    buildJsonObject {
                                                        put(
                                                            "inlineData",
                                                            buildJsonObject {
                                                                put("mimeType", part.mimeType)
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
                                                    put(
                                                        "functionCall",
                                                        buildJsonObject {
                                                            put("name", tc.name)
                                                            put("args", tc.argumentsJson)
                                                        },
                                                    )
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

        put(
            "generationConfig",
            buildJsonObject {
                put("temperature", request.temperature ?: config.temperature)
                put("maxOutputTokens", request.maxOutputTokens ?: config.maxOutputTokens)
                if (request.responseFormat == AiResponseFormat.JSON_OBJECT) {
                    put("responseMimeType", "application/json")
                }
            },
        )

        if (request.tools.isNotEmpty()) {
            put(
                "tools",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put(
                                "functionDeclarations",
                                buildJsonArray {
                                    request.tools.forEach { t ->
                                        add(
                                            buildJsonObject {
                                                put("name", t.name)
                                                put("description", t.description)
                                                put("parameters", t.parametersSchema)
                                            },
                                        )
                                    }
                                },
                            )
                        },
                    )
                },
            )
        }
    }
}
