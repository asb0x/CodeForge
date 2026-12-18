package io.codeforge.android.core.context.retrieval

import io.codeforge.android.core.ai.model.AiProviderConfig
import io.codeforge.android.core.ai.model.AiProviderType
import io.codeforge.android.core.ai.network.RetryPolicy
import io.codeforge.android.core.ai.network.StreamingHttpExecutor
import io.codeforge.android.core.ai.security.AiApiKeyVault
import io.codeforge.android.core.ai.security.EndpointSecurityPolicy
import io.codeforge.android.core.ai.security.EndpointValidation
import io.codeforge.android.core.common.CodeForgeDispatchers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

interface AiEmbeddingClient {
    suspend fun embedText(config: AiProviderConfig, text: String): FloatArray?
}

/**
 * Optional embedding client supporting OpenAI-compatible `/embeddings` and Ollama `/api/embeddings`.
 * Returns `null` on unsupported providers or transient failures so retrieval cleanly falls back to FTS.
 */
@Singleton
class HttpAiEmbeddingClient @Inject constructor(
    private val httpClient: OkHttpClient,
    private val keyVault: AiApiKeyVault,
    private val dispatchers: CodeForgeDispatchers,
) : AiEmbeddingClient {

    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override suspend fun embedText(config: AiProviderConfig, text: String): FloatArray? {
        if (!config.supportsEmbeddings || text.isBlank()) return null
        val endpoint = (EndpointSecurityPolicy.validate(config.endpoint, config.mode) as? EndpointValidation.Allowed)
            ?.normalizedUrl ?: return null

        val clipped = text.take(4000)
        return when (config.type) {
            AiProviderType.OPENAI_COMPATIBLE -> embedOpenAi(config, endpoint, clipped)
            AiProviderType.OLLAMA -> embedOllama(config, endpoint, clipped)
            else -> null
        }
    }

    private suspend fun embedOpenAi(
        config: AiProviderConfig,
        baseUrl: String,
        input: String,
    ): FloatArray? {
        val apiKey = keyVault.getKey(config.id)
        val url = if (baseUrl.endsWith("/v1")) "$baseUrl/embeddings" else "$baseUrl/v1/embeddings"
        val body = buildJsonObject {
            put("model", "text-embedding-3-small")
            put("input", input)
        }.toString()
        val req = Request.Builder()
            .url(url)
            .post(body.toRequestBody(jsonMediaType))
            .apply {
                if (!apiKey.isNullOrBlank()) header("Authorization", "Bearer $apiKey")
            }
            .build()

        val raw = StreamingHttpExecutor.executeUnary(
            client = httpClient,
            request = req,
            dispatchers = dispatchers,
            timeoutSeconds = 15,
            retryPolicy = RetryPolicy(maxAttempts = 1),
        ).getOrNull() ?: return null

        return runCatching {
            val root = json.parseToJsonElement(raw).jsonObject
            val arr = (root["data"] as? JsonArray)?.firstOrNull()?.jsonObject?.get("embedding")?.jsonArray
                ?: return@runCatching null
            FloatArray(arr.size) { i -> arr[i].jsonPrimitive.floatOrNull ?: 0f }
        }.getOrNull()
    }

    private suspend fun embedOllama(
        config: AiProviderConfig,
        baseUrl: String,
        input: String,
    ): FloatArray? {
        val body = buildJsonObject {
            put("model", config.defaultModelId)
            put("prompt", input)
        }.toString()
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/api/embeddings")
            .post(body.toRequestBody(jsonMediaType))
            .build()

        val raw = StreamingHttpExecutor.executeUnary(
            client = httpClient,
            request = req,
            dispatchers = dispatchers,
            timeoutSeconds = 15,
            retryPolicy = RetryPolicy(maxAttempts = 1),
        ).getOrNull() ?: return null

        return runCatching {
            val arr = json.parseToJsonElement(raw).jsonObject["embedding"]?.jsonArray
                ?: return@runCatching null
            FloatArray(arr.size) { i -> arr[i].jsonPrimitive.floatOrNull ?: 0f }
        }.getOrNull()
    }

    companion object {
        fun cosineSimilarity(a: FloatArray, b: FloatArray): Double {
            if (a.isEmpty() || a.size != b.size) return 0.0
            var dot = 0.0
            var normA = 0.0
            var normB = 0.0
            for (i in a.indices) {
                val va = a[i].toDouble()
                val vb = b[i].toDouble()
                dot += va * vb
                normA += va * va
                normB += vb * vb
            }
            val denom = sqrt(normA) * sqrt(normB)
            return if (denom <= 1e-9) 0.0 else (dot / denom).coerceIn(-1.0, 1.0)
        }
    }
}
