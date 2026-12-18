package io.codeforge.android.core.ai.provider

import io.codeforge.android.core.ai.model.AiProvider
import io.codeforge.android.core.ai.model.AiProviderConfig
import io.codeforge.android.core.ai.model.AiProviderType
import io.codeforge.android.core.ai.security.AiApiKeyVault
import io.codeforge.android.core.common.CodeForgeDispatchers
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AiProviderFactory @Inject constructor(
    private val httpClient: OkHttpClient,
    private val keyVault: AiApiKeyVault,
    private val dispatchers: CodeForgeDispatchers,
) {
    fun create(config: AiProviderConfig): AiProvider = when (config.type) {
        AiProviderType.OPENAI_COMPATIBLE -> OpenAiCompatibleProvider(
            config = config,
            httpClient = httpClient,
            keyVault = keyVault,
            dispatchers = dispatchers,
        )
        AiProviderType.ANTHROPIC -> AnthropicProvider(
            config = config,
            httpClient = httpClient,
            keyVault = keyVault,
            dispatchers = dispatchers,
        )
        AiProviderType.GEMINI -> GeminiProvider(
            config = config,
            httpClient = httpClient,
            keyVault = keyVault,
            dispatchers = dispatchers,
        )
        AiProviderType.OLLAMA -> OllamaProvider(
            config = config,
            httpClient = httpClient,
            dispatchers = dispatchers,
        )
        AiProviderType.ON_DEVICE -> OnDeviceStubProvider(config = config)
    }
}
