package io.codeforge.android.feature.aireview

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.codeforge.android.core.ai.config.AiConfigRepository
import io.codeforge.android.core.ai.config.AiWorkspaceSettings
import io.codeforge.android.core.ai.model.AiProviderConfig
import io.codeforge.android.core.ai.model.AiProviderMode
import io.codeforge.android.core.aiactions.review.AiReviewAndTestUseCase
import io.codeforge.android.core.aiactions.review.GeneratedTestsResult
import io.codeforge.android.core.aiactions.review.ReviewOutcome
import io.codeforge.android.core.editor.EditorTabState
import io.codeforge.android.core.storage.ProjectRoot
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AiReviewUiState(
    val workspaceSettings: AiWorkspaceSettings = AiWorkspaceSettings(),
    val reviewOutcome: ReviewOutcome? = null,
    val generatedTests: GeneratedTestsResult? = null,
    val isBusy: Boolean = false,
    val pendingCloudConsentProvider: AiProviderConfig? = null,
)

@HiltViewModel
class AiReviewViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val aiConfigRepository: AiConfigRepository,
    private val reviewUseCase: AiReviewAndTestUseCase,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AiReviewUiState())
    val uiState: StateFlow<AiReviewUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null
    private var pendingAfterConsent: (() -> Unit)? = null

    init {
        viewModelScope.launch {
            aiConfigRepository.settings.collect { ws ->
                _uiState.update { it.copy(workspaceSettings = ws) }
            }
        }
    }

    fun startReview(
        projectRoot: ProjectRoot?,
        activeTab: EditorTabState?,
        preferGitDiff: Boolean,
    ) {
        val provider = _uiState.value.workspaceSettings.activeProvider ?: return
        val block = {
            activeJob?.cancel()
            activeJob = viewModelScope.launch {
                _uiState.update { it.copy(isBusy = true) }
                reviewUseCase.reviewGitDiffOrFile(
                    projectRoot = projectRoot,
                    appFilesDir = appContext.filesDir,
                    activeTab = activeTab,
                    providerConfig = provider,
                    preferGitDiff = preferGitDiff,
                    redactSecrets = _uiState.value.workspaceSettings.secretRedactionEnabled,
                ).collect { outcome ->
                    _uiState.update {
                        it.copy(
                            reviewOutcome = outcome,
                            isBusy = outcome.isStreaming,
                        )
                    }
                }
            }
        }
        gateCloudConsent(provider) { block() }
    }

    fun generateTests(
        tab: EditorTabState,
        selectedText: String?,
    ) {
        val provider = _uiState.value.workspaceSettings.activeProvider ?: return
        val block = {
            activeJob?.cancel()
            activeJob = viewModelScope.launch {
                _uiState.update { it.copy(isBusy = true) }
                val res = reviewUseCase.generateTestsForTab(
                    tab = tab,
                    selectedText = selectedText,
                    providerConfig = provider,
                    redactSecrets = _uiState.value.workspaceSettings.secretRedactionEnabled,
                )
                _uiState.update { it.copy(generatedTests = res, isBusy = false) }
            }
        }
        gateCloudConsent(provider) { block() }
    }

    fun saveAndRunGeneratedTests(
        projectRoot: ProjectRoot?,
        sourceTab: EditorTabState,
        preferTermux: Boolean,
    ) {
        val current = _uiState.value.generatedTests ?: return
        if (current.testCode.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val (code, output) = reviewUseCase.saveAndRunGeneratedTest(
                projectRoot = projectRoot,
                sourceTab = sourceTab,
                testFileName = current.testFileName,
                testRelativePath = current.testRelativePath,
                testCode = current.testCode,
                preferTermux = preferTermux,
            )
            _uiState.update {
                it.copy(
                    isBusy = false,
                    generatedTests = current.copy(runExitCode = code, runOutput = output),
                )
            }
        }
    }

    fun confirmCloudConsent() {
        viewModelScope.launch {
            aiConfigRepository.setCloudConsentGranted(true)
            _uiState.update { it.copy(pendingCloudConsentProvider = null) }
            pendingAfterConsent?.invoke()
            pendingAfterConsent = null
        }
    }

    fun dismissCloudConsent() {
        pendingAfterConsent = null
        _uiState.update { it.copy(pendingCloudConsentProvider = null) }
    }

    fun cancelActive() {
        activeJob?.cancel()
        _uiState.update { it.copy(isBusy = false) }
    }

    private fun gateCloudConsent(provider: AiProviderConfig, action: () -> Unit) {
        if (provider.mode == AiProviderMode.CLOUD && !_uiState.value.workspaceSettings.cloudConsentGranted) {
            pendingAfterConsent = action
            _uiState.update { it.copy(pendingCloudConsentProvider = provider) }
        } else {
            action()
        }
    }
}
