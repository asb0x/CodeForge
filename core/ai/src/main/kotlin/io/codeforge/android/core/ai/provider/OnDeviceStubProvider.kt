package io.codeforge.android.core.ai.provider

import io.codeforge.android.core.ai.model.AiCapabilities
import io.codeforge.android.core.ai.model.AiError
import io.codeforge.android.core.ai.model.AiEvent
import io.codeforge.android.core.ai.model.AiModelInfo
import io.codeforge.android.core.ai.model.AiProvider
import io.codeforge.android.core.ai.model.AiProviderConfig
import io.codeforge.android.core.ai.model.AiRequest
import io.codeforge.android.core.common.AppResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Honest on-device inference contract stub.
 * Reports unsupported capabilities accurately and never emits fake or simulated inference output.
 */
class OnDeviceStubProvider(
    override val config: AiProviderConfig,
) : AiProvider {

    override fun capabilities(): AiCapabilities = AiCapabilities(
        streaming = false,
        toolCalling = false,
        vision = false,
        structuredOutput = false,
        maxContextTokens = 0,
        supportsEmbeddings = false,
    )

    override suspend fun listModels(): AppResult<List<AiModelInfo>> =
        AppResult.Error(UNSUPPORTED_REASON)

    override fun chat(request: AiRequest): Flow<AiEvent> = flow {
        emit(AiEvent.Error(AiError.Unsupported(UNSUPPORTED_REASON)))
    }

    override suspend fun testConnection(): AppResult<String> =
        AppResult.Error(UNSUPPORTED_REASON)

    companion object {
        const val UNSUPPORTED_REASON =
            "On-device local model inference (GGUF/MediaPipe) is not supported in this build. " +
                "Use a Local Network provider (Ollama / LM Studio / llama.cpp server) or a Cloud provider."
    }
}
