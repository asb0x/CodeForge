package io.codeforge.android.feature.aisettings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.codeforge.android.core.ai.config.AiConfigRepository
import io.codeforge.android.core.ai.config.AiWorkspaceSettings
import io.codeforge.android.core.ai.device.DeviceResourceInspector
import io.codeforge.android.core.ai.device.ModelResourceAssessment
import io.codeforge.android.core.ai.model.AiCapabilities
import io.codeforge.android.core.ai.model.AiModelInfo
import io.codeforge.android.core.ai.model.AiProviderConfig
import io.codeforge.android.core.ai.model.AiProviderMode
import io.codeforge.android.core.ai.model.AiProviderType
import io.codeforge.android.core.ai.provider.AiProviderFactory
import io.codeforge.android.core.ai.security.AiApiKeyVault
import io.codeforge.android.core.ai.security.EndpointSecurityPolicy
import io.codeforge.android.core.ai.security.EndpointValidation
import io.codeforge.android.core.ai.security.ProjectPrivacyRules
import io.codeforge.android.core.common.AppResult
import io.codeforge.android.core.context.indexer.ProjectContextManager
import io.codeforge.android.core.context.model.IndexStats
import io.codeforge.android.core.context.model.IndexingState
import io.codeforge.android.core.context.store.ContextIndexStore
import io.codeforge.android.core.storage.ProjectRoot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class AiSettingsUiState(
    val settings: AiWorkspaceSettings = AiWorkspaceSettings(),
    val hasStoredKeyForActive: Boolean = false,
    val endpointValidation: EndpointValidation? = null,
    val capabilities: AiCapabilities? = null,
    val resourceAssessment: ModelResourceAssessment? = null,
    val availableModels: List<AiModelInfo> = emptyList(),
    val connectionStatus: String? = null,
    val isTestingConnection: Boolean = false,
    val isRefreshingModels: Boolean = false,
    val indexingState: IndexingState = IndexingState.Idle,
    val indexStats: IndexStats = IndexStats(),
)

@HiltViewModel
class AiSettingsViewModel @Inject constructor(
    private val configRepository: AiConfigRepository,
    private val keyVault: AiApiKeyVault,
    private val providerFactory: AiProviderFactory,
    private val resourceInspector: DeviceResourceInspector,
    private val contextManager: ProjectContextManager,
    private val indexStore: ContextIndexStore,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AiSettingsUiState())
    val uiState: StateFlow<AiSettingsUiState> = _uiState.asStateFlow()

    private var boundProjectRoot: ProjectRoot? = null

    init {
        viewModelScope.launch {
            configRepository.settings.collect { ws ->
                _uiState.update { it.copy(settings = ws) }
                ws.activeProvider?.let { refreshProviderMetadata(it) }
            }
        }
        viewModelScope.launch {
            contextManager.state.collect { idxState ->
                _uiState.update { it.copy(indexingState = idxState) }
                boundProjectRoot?.let { root ->
                    val stats = indexStore.getStats(root.rootUriString)
                    _uiState.update { it.copy(indexStats = stats) }
                }
            }
        }
    }

    fun bindProject(projectRoot: ProjectRoot?) {
        boundProjectRoot = projectRoot
        viewModelScope.launch {
            val key = projectRoot?.rootUriString ?: return@launch
            _uiState.update { it.copy(indexStats = indexStore.getStats(key)) }
        }
    }

    fun selectProvider(providerId: String) {
        viewModelScope.launch {
            configRepository.setActiveProvider(providerId)
            _uiState.update { it.copy(connectionStatus = null, availableModels = emptyList()) }
        }
    }

    fun saveProviderConfig(updated: AiProviderConfig, newApiKey: String?) {
        viewModelScope.launch {
            configRepository.upsertProvider(updated)
            if (!newApiKey.isNullOrBlank()) {
                keyVault.saveKey(updated.id, newApiKey.trim())
            }
            refreshProviderMetadata(updated)
        }
    }

    fun clearApiKey(providerId: String) {
        viewModelScope.launch {
            keyVault.deleteKey(providerId)
            _uiState.update { it.copy(hasStoredKeyForActive = false, connectionStatus = "API key cleared") }
        }
    }

    fun addCustomProvider(
        name: String,
        type: AiProviderType,
        mode: AiProviderMode,
        endpoint: String,
        modelId: String,
    ) {
        val id = "custom_${UUID.randomUUID().toString().take(8)}"
        val cfg = AiProviderConfig(
            id = id,
            name = name.ifBlank { "Custom Provider" },
            type = type,
            mode = mode,
            endpoint = endpoint.trim(),
            defaultModelId = modelId.ifBlank { "default" },
        )
        viewModelScope.launch {
            configRepository.upsertProvider(cfg)
            configRepository.setActiveProvider(id)
        }
    }

    fun deleteProvider(providerId: String) {
        viewModelScope.launch {
            keyVault.deleteKey(providerId)
            configRepository.deleteProvider(providerId)
        }
    }

    fun testConnection(config: AiProviderConfig) {
        viewModelScope.launch {
            _uiState.update { it.copy(isTestingConnection = true, connectionStatus = "Testing...") }
            val provider = providerFactory.create(config)
            val msg = when (val res = provider.testConnection()) {
                is AppResult.Success -> res.value
                is AppResult.Error -> "Failed: ${res.message}"
            }
            _uiState.update { it.copy(isTestingConnection = false, connectionStatus = msg) }
        }
    }

    fun refreshModels(config: AiProviderConfig) {
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingModels = true) }
            val provider = providerFactory.create(config)
            when (val res = provider.listModels()) {
                is AppResult.Success -> _uiState.update {
                    it.copy(
                        isRefreshingModels = false,
                        availableModels = res.value,
                        connectionStatus = "Loaded ${res.value.size} model(s)",
                    )
                }
                is AppResult.Error -> _uiState.update {
                    it.copy(
                        isRefreshingModels = false,
                        connectionStatus = "Model list failed: ${res.message}",
                    )
                }
            }
        }
    }

    fun setCloudConsentGranted(granted: Boolean) {
        viewModelScope.launch { configRepository.setCloudConsentGranted(granted) }
    }

    fun setSecretRedactionEnabled(enabled: Boolean) {
        viewModelScope.launch { configRepository.setSecretRedactionEnabled(enabled) }
    }

    fun setTelemetryOptIn(optIn: Boolean) {
        viewModelScope.launch { configRepository.setTelemetryOptIn(optIn) }
    }

    fun saveProjectPrivacyRules(projectKey: String, denyCsv: String, allowCsv: String) {
        val rules = ProjectPrivacyRules(
            extraDenyPatterns = denyCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() },
            explicitAllowPatterns = allowCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() },
        )
        viewModelScope.launch {
            configRepository.setProjectPrivacyRules(projectKey, rules)
        }
    }

    fun rebuildIndex(projectRoot: ProjectRoot?) {
        val root = projectRoot ?: return
        val rules = _uiState.value.settings.projectPrivacyRules[root.rootUriString] ?: ProjectPrivacyRules()
        contextManager.startIncrementalIndex(root, rules, forceRebuild = true)
    }

    fun clearIndex(projectRoot: ProjectRoot?) {
        val key = projectRoot?.rootUriString ?: return
        viewModelScope.launch {
            contextManager.clearIndex(key)
            _uiState.update { it.copy(indexStats = indexStore.getStats(key)) }
        }
    }

    private suspend fun refreshProviderMetadata(config: AiProviderConfig) {
        val provider = providerFactory.create(config)
        val caps = provider.capabilities()
        val hasKey = keyVault.hasKey(config.id)
        val endpointVal = EndpointSecurityPolicy.validate(config.endpoint, config.mode)
        val assessment = if (config.mode != AiProviderMode.CLOUD) {
            resourceInspector.assessModel(config.defaultModelId)
        } else {
            null
        }
        _uiState.update {
            it.copy(
                hasStoredKeyForActive = hasKey,
                endpointValidation = endpointVal,
                capabilities = caps,
                resourceAssessment = assessment,
            )
        }
    }
}
