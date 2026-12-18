package io.codeforge.android.core.ai.config

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import io.codeforge.android.core.ai.model.AiProviderConfig
import io.codeforge.android.core.ai.model.AiProviderMode
import io.codeforge.android.core.ai.model.AiProviderType
import io.codeforge.android.core.ai.security.ProjectPrivacyRules
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private val Context.aiSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "codeforge_ai_settings",
)

data class AiWorkspaceSettings(
    val providers: List<AiProviderConfig> = defaultProviderPresets(),
    val activeProviderId: String = "openai_default",
    val cloudConsentGranted: Boolean = false,
    val secretRedactionEnabled: Boolean = true,
    val telemetryOptIn: Boolean = false,
    val projectPrivacyRules: Map<String, ProjectPrivacyRules> = emptyMap(),
) {
    val activeProvider: AiProviderConfig?
        get() = providers.firstOrNull { it.id == activeProviderId && it.enabled }
            ?: providers.firstOrNull { it.enabled }
            ?: providers.firstOrNull()
}

fun defaultProviderPresets(): List<AiProviderConfig> = listOf(
    AiProviderConfig(
        id = "openai_default",
        name = "OpenAI",
        type = AiProviderType.OPENAI_COMPATIBLE,
        mode = AiProviderMode.CLOUD,
        endpoint = "https://api.openai.com/v1",
        defaultModelId = "gpt-4o-mini",
        supportsEmbeddings = true,
    ),
    AiProviderConfig(
        id = "anthropic_default",
        name = "Anthropic",
        type = AiProviderType.ANTHROPIC,
        mode = AiProviderMode.CLOUD,
        endpoint = "https://api.anthropic.com",
        defaultModelId = "claude-sonnet-4-20250514",
    ),
    AiProviderConfig(
        id = "gemini_default",
        name = "Google Gemini",
        type = AiProviderType.GEMINI,
        mode = AiProviderMode.CLOUD,
        endpoint = "https://generativelanguage.googleapis.com",
        defaultModelId = "gemini-2.5-flash",
        supportsEmbeddings = true,
    ),
    AiProviderConfig(
        id = "openrouter_default",
        name = "OpenRouter",
        type = AiProviderType.OPENAI_COMPATIBLE,
        mode = AiProviderMode.CLOUD,
        endpoint = "https://openrouter.ai/api/v1",
        defaultModelId = "anthropic/claude-sonnet-4",
    ),
    AiProviderConfig(
        id = "ollama_local",
        name = "Ollama (Local)",
        type = AiProviderType.OLLAMA,
        mode = AiProviderMode.LOCAL_NETWORK,
        endpoint = "http://127.0.0.1:11434",
        defaultModelId = "qwen2.5-coder:7b",
        supportsEmbeddings = true,
    ),
    AiProviderConfig(
        id = "lmstudio_local",
        name = "LM Studio / llama.cpp",
        type = AiProviderType.OPENAI_COMPATIBLE,
        mode = AiProviderMode.LOCAL_NETWORK,
        endpoint = "http://127.0.0.1:1234/v1",
        defaultModelId = "local-model",
    ),
    AiProviderConfig(
        id = "on_device_stub",
        name = "On-Device (Unavailable)",
        type = AiProviderType.ON_DEVICE,
        mode = AiProviderMode.ON_DEVICE,
        endpoint = "",
        defaultModelId = "unsupported",
        enabled = true,
    ),
)

@Singleton
class AiConfigRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private object Keys {
        val PROVIDERS_JSON = stringPreferencesKey("ai_providers_json")
        val ACTIVE_PROVIDER_ID = stringPreferencesKey("ai_active_provider_id")
        val CLOUD_CONSENT = booleanPreferencesKey("ai_cloud_consent_granted")
        val SECRET_REDACTION = booleanPreferencesKey("ai_secret_redaction_enabled")
        val TELEMETRY_OPT_IN = booleanPreferencesKey("ai_telemetry_opt_in")
        val PROJECT_PRIVACY_JSON = stringPreferencesKey("ai_project_privacy_rules")
    }

    val settings: Flow<AiWorkspaceSettings> = context.aiSettingsDataStore.data.map { prefs ->
        val providers = prefs[Keys.PROVIDERS_JSON]?.let { raw ->
            runCatching { json.decodeFromString<List<AiProviderConfig>>(raw) }.getOrNull()
        }?.takeIf { it.isNotEmpty() } ?: defaultProviderPresets()

        val privacyMap = prefs[Keys.PROJECT_PRIVACY_JSON]?.let { raw ->
            runCatching { json.decodeFromString<Map<String, ProjectPrivacyRules>>(raw) }.getOrNull()
        }.orEmpty()

        AiWorkspaceSettings(
            providers = providers,
            activeProviderId = prefs[Keys.ACTIVE_PROVIDER_ID] ?: providers.first().id,
            cloudConsentGranted = prefs[Keys.CLOUD_CONSENT] ?: false,
            secretRedactionEnabled = prefs[Keys.SECRET_REDACTION] ?: true,
            telemetryOptIn = prefs[Keys.TELEMETRY_OPT_IN] ?: false,
            projectPrivacyRules = privacyMap,
        )
    }

    suspend fun setActiveProvider(providerId: String) {
        context.aiSettingsDataStore.edit { it[Keys.ACTIVE_PROVIDER_ID] = providerId }
    }

    suspend fun upsertProvider(config: AiProviderConfig) {
        context.aiSettingsDataStore.edit { prefs ->
            val current = prefs[Keys.PROVIDERS_JSON]?.let { raw ->
                runCatching { json.decodeFromString<List<AiProviderConfig>>(raw) }.getOrNull()
            } ?: defaultProviderPresets()
            val updated = if (current.any { it.id == config.id }) {
                current.map { if (it.id == config.id) config else it }
            } else {
                current + config
            }
            prefs[Keys.PROVIDERS_JSON] = json.encodeToString(updated)
        }
    }

    suspend fun deleteProvider(providerId: String) {
        context.aiSettingsDataStore.edit { prefs ->
            val current = prefs[Keys.PROVIDERS_JSON]?.let { raw ->
                runCatching { json.decodeFromString<List<AiProviderConfig>>(raw) }.getOrNull()
            } ?: defaultProviderPresets()
            val remaining = current.filterNot { it.id == providerId }
            if (remaining.isNotEmpty()) {
                prefs[Keys.PROVIDERS_JSON] = json.encodeToString(remaining)
                if (prefs[Keys.ACTIVE_PROVIDER_ID] == providerId) {
                    prefs[Keys.ACTIVE_PROVIDER_ID] = remaining.first().id
                }
            }
        }
    }

    suspend fun setCloudConsentGranted(granted: Boolean) {
        context.aiSettingsDataStore.edit { it[Keys.CLOUD_CONSENT] = granted }
    }

    suspend fun setSecretRedactionEnabled(enabled: Boolean) {
        context.aiSettingsDataStore.edit { it[Keys.SECRET_REDACTION] = enabled }
    }

    suspend fun setTelemetryOptIn(optIn: Boolean) {
        context.aiSettingsDataStore.edit { it[Keys.TELEMETRY_OPT_IN] = optIn }
    }

    suspend fun setProjectPrivacyRules(projectKey: String, rules: ProjectPrivacyRules) {
        context.aiSettingsDataStore.edit { prefs ->
            val map = prefs[Keys.PROJECT_PRIVACY_JSON]?.let { raw ->
                runCatching { json.decodeFromString<Map<String, ProjectPrivacyRules>>(raw) }.getOrNull()
            }.orEmpty().toMutableMap()
            map[projectKey] = rules
            prefs[Keys.PROJECT_PRIVACY_JSON] = json.encodeToString(map)
        }
    }
}
