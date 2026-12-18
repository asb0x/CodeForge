package io.codeforge.android.core.ai.model

import io.codeforge.android.core.common.AppResult
import kotlinx.coroutines.flow.Flow

/**
 * Unified contract implemented by all cloud, local-network, and on-device AI providers.
 * Streams must respect coroutine cancellation and close underlying HTTP/stream resources.
 */
interface AiProvider {
    val config: AiProviderConfig

    fun capabilities(): AiCapabilities

    suspend fun listModels(): AppResult<List<AiModelInfo>>

    fun chat(request: AiRequest): Flow<AiEvent>

    suspend fun testConnection(): AppResult<String>
}
