package io.codeforge.android.feature.aichat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.codeforge.android.core.ai.config.AiConfigRepository
import io.codeforge.android.core.ai.config.AiWorkspaceSettings
import io.codeforge.android.core.ai.model.AiProviderConfig
import io.codeforge.android.core.ai.model.AiProviderMode
import io.codeforge.android.core.ai.security.ProjectPrivacyRules
import io.codeforge.android.core.aiactions.chat.AiChatContextInput
import io.codeforge.android.core.aiactions.chat.AiChatUseCase
import io.codeforge.android.core.aiactions.chat.ChatHistoryStore
import io.codeforge.android.core.aiactions.chat.ChatMessageItem
import io.codeforge.android.core.aiactions.chat.ChatSession
import io.codeforge.android.core.aiactions.chat.ChatTurnUpdate
import io.codeforge.android.core.aiactions.chat.ContextChipType
import io.codeforge.android.core.aiactions.chat.EditorAiAction
import io.codeforge.android.core.aiactions.diff.FilePatchProposal
import io.codeforge.android.core.aiactions.diff.PatchApplier
import io.codeforge.android.core.aiactions.diff.PatchApplyResult
import io.codeforge.android.core.aiactions.diff.PatchProposalStatus
import io.codeforge.android.core.aiactions.diff.UndoSnapshot
import io.codeforge.android.core.common.AppResult
import io.codeforge.android.core.editor.EditorSelectionInfo
import io.codeforge.android.core.editor.EditorTabState
import io.codeforge.android.core.storage.ProjectRoot
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class AiChatUiState(
    val workspaceSettings: AiWorkspaceSettings = AiWorkspaceSettings(),
    val activeSession: ChatSession? = null,
    val messages: List<ChatMessageItem> = emptyList(),
    val selectedContextChips: Set<ContextChipType> = setOf(ContextChipType.ACTIVE_FILE, ContextChipType.PROJECT_INDEX),
    val isStreaming: Boolean = false,
    val pendingCloudConsentProvider: AiProviderConfig? = null,
    val lastUndoSnapshot: UndoSnapshot? = null,
    val stalePatchMessage: String? = null,
)

@HiltViewModel
class AiWorkspaceViewModel @Inject constructor(
    private val aiConfigRepository: AiConfigRepository,
    private val aiChatUseCase: AiChatUseCase,
    private val chatHistoryStore: ChatHistoryStore,
    private val patchApplier: PatchApplier,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AiChatUiState())
    val uiState: StateFlow<AiChatUiState> = _uiState.asStateFlow()

    private var activeProjectKey: String = ""
    private var streamJob: Job? = null
    private var historyObserveJob: Job? = null
    private var pendingActionAfterConsent: (() -> Unit)? = null

    init {
        viewModelScope.launch {
            aiConfigRepository.settings.collect { settings ->
                _uiState.update { it.copy(workspaceSettings = settings) }
            }
        }
    }

    fun bindProject(projectRoot: ProjectRoot?) {
        val key = projectRoot?.rootUriString ?: "no_project"
        if (key == activeProjectKey && _uiState.value.activeSession != null) return
        activeProjectKey = key

        viewModelScope.launch {
            val sessions = chatHistoryStore.observeSessions(key).first()
            val session = sessions.firstOrNull() ?: createSessionModel(key)
            chatHistoryStore.upsertSession(session)
            bindSession(session)
        }
    }

    fun startNewSession() {
        val key = activeProjectKey.ifEmpty { "no_project" }
        stopStreaming()
        viewModelScope.launch {
            val session = createSessionModel(key)
            chatHistoryStore.upsertSession(session)
            bindSession(session)
        }
    }

    private fun bindSession(session: ChatSession) {
        _uiState.update { it.copy(activeSession = session, stalePatchMessage = null) }
        historyObserveJob?.cancel()
        historyObserveJob = viewModelScope.launch {
            chatHistoryStore.observeMessages(session.id).collect { persisted ->
                // Preserve in-memory patchProposals attached to matching message IDs
                val currentById = _uiState.value.messages.associateBy { it.id }
                val merged = persisted.map { item ->
                    val existing = currentById[item.id]
                    if (existing?.patchProposal != null && item.patchProposal == null) {
                        item.copy(patchProposal = existing.patchProposal)
                    } else {
                        item
                    }
                }
                if (!_uiState.value.isStreaming) {
                    _uiState.update { it.copy(messages = merged) }
                }
            }
        }
    }

    fun selectProvider(providerId: String) {
        viewModelScope.launch {
            aiConfigRepository.setActiveProvider(providerId)
        }
    }

    fun toggleContextChip(chip: ContextChipType) {
        _uiState.update { state ->
            val next = if (chip in state.selectedContextChips) {
                state.selectedContextChips - chip
            } else {
                state.selectedContextChips + chip
            }
            state.copy(selectedContextChips = next)
        }
    }

    fun sendChat(
        prompt: String,
        projectRoot: ProjectRoot?,
        activeTab: EditorTabState?,
        selection: EditorSelectionInfo?,
    ) {
        val provider = _uiState.value.workspaceSettings.activeProvider ?: return
        val runBlock = {
            executeChatTurn(prompt, provider, projectRoot, activeTab, selection)
        }
        if (requiresCloudConsent(provider)) {
            pendingActionAfterConsent = runBlock
            _uiState.update { it.copy(pendingCloudConsentProvider = provider) }
        } else {
            runBlock()
        }
    }

    fun runEditorAction(
        action: EditorAiAction,
        tab: EditorTabState,
        selection: EditorSelectionInfo?,
        extraInstruction: String,
        projectRoot: ProjectRoot?,
    ) {
        val provider = _uiState.value.workspaceSettings.activeProvider ?: return
        val runBlock = {
            executeEditorActionTurn(action, tab, selection, extraInstruction, provider, projectRoot)
        }
        if (requiresCloudConsent(provider)) {
            pendingActionAfterConsent = runBlock
            _uiState.update { it.copy(pendingCloudConsentProvider = provider) }
        } else {
            runBlock()
        }
    }

    fun confirmCloudConsent() {
        viewModelScope.launch {
            aiConfigRepository.setCloudConsentGranted(true)
            _uiState.update { it.copy(pendingCloudConsentProvider = null) }
            pendingActionAfterConsent?.invoke()
            pendingActionAfterConsent = null
        }
    }

    fun dismissCloudConsent() {
        pendingActionAfterConsent = null
        _uiState.update { it.copy(pendingCloudConsentProvider = null) }
    }

    fun stopStreaming() {
        streamJob?.cancel()
        streamJob = null
        _uiState.update { state ->
            state.copy(
                isStreaming = false,
                messages = state.messages.map {
                    if (it.isStreaming) it.copy(isStreaming = false) else it
                },
            )
        }
    }

    fun togglePatchHunk(proposalId: String, hunkId: String) {
        _uiState.update { state ->
            state.copy(
                messages = state.messages.map { msg ->
                    val p = msg.patchProposal
                    if (p != null && p.id == proposalId) {
                        msg.copy(patchProposal = p.toggleHunk(hunkId))
                    } else {
                        msg
                    }
                },
            )
        }
    }

    fun applyPatch(
        proposal: FilePatchProposal,
        projectRoot: ProjectRoot?,
        onFileUpdated: (uriString: String, newContent: String, message: String) -> Unit,
    ) {
        viewModelScope.launch {
            when (val res = patchApplier.applyPatch(proposal, projectRoot)) {
                is PatchApplyResult.Applied -> {
                    _uiState.update { state ->
                        state.copy(
                            lastUndoSnapshot = res.snapshot,
                            stalePatchMessage = null,
                            messages = state.messages.map { msg ->
                                if (msg.patchProposal?.id == proposal.id) {
                                    msg.copy(patchProposal = proposal.copy(status = PatchProposalStatus.APPLIED))
                                } else {
                                    msg
                                }
                            },
                        )
                    }
                    onFileUpdated(proposal.fileUriString, res.updatedContent, "Applied patch to ${proposal.relativePath}")
                }
                is PatchApplyResult.Stale -> {
                    _uiState.update { state ->
                        state.copy(
                            stalePatchMessage = res.message,
                            messages = state.messages.map { msg ->
                                if (msg.patchProposal?.id == proposal.id) {
                                    msg.copy(patchProposal = proposal.copy(status = PatchProposalStatus.STALE))
                                } else {
                                    msg
                                }
                            },
                        )
                    }
                }
                is PatchApplyResult.Failed -> {
                    _uiState.update { it.copy(stalePatchMessage = res.message) }
                }
            }
        }
    }

    fun rejectPatch(proposalId: String) {
        _uiState.update { state ->
            state.copy(
                messages = state.messages.map { msg ->
                    val p = msg.patchProposal
                    if (p != null && p.id == proposalId) {
                        msg.copy(patchProposal = p.copy(status = PatchProposalStatus.REJECTED))
                    } else {
                        msg
                    }
                },
            )
        }
    }

    fun undoLastPatch(
        snapshot: UndoSnapshot,
        onFileRestored: (uriString: String, restoredContent: String, message: String) -> Unit,
    ) {
        viewModelScope.launch {
            when (val res = patchApplier.undo(snapshot)) {
                is AppResult.Success -> {
                    _uiState.update { it.copy(lastUndoSnapshot = null, stalePatchMessage = null) }
                    onFileRestored(snapshot.fileUriString, res.value, "Reverted patch on ${snapshot.relativePath}")
                }
                is AppResult.Error -> {
                    _uiState.update { it.copy(stalePatchMessage = "Undo failed: ${res.message}") }
                }
            }
        }
    }

    private fun executeChatTurn(
        prompt: String,
        provider: AiProviderConfig,
        projectRoot: ProjectRoot?,
        activeTab: EditorTabState?,
        selection: EditorSelectionInfo?,
    ) {
        streamJob?.cancel()
        streamJob = viewModelScope.launch {
            val session = ensureSession(projectRoot)
            val ws = _uiState.value.workspaceSettings
            val privacyRules = ws.projectPrivacyRules[session.projectKey] ?: ProjectPrivacyRules()
            val prior = _uiState.value.messages
            val input = AiChatContextInput(
                projectRoot = projectRoot,
                activeTab = activeTab,
                selection = selection,
                selectedChips = _uiState.value.selectedContextChips,
                privacyRules = privacyRules,
                redactSecrets = ws.secretRedactionEnabled,
            )

            _uiState.update { it.copy(isStreaming = true, stalePatchMessage = null) }
            aiChatUseCase.sendChatMessage(
                session = session,
                userPrompt = prompt,
                providerConfig = provider,
                modelId = provider.defaultModelId,
                contextInput = input,
                priorHistory = prior,
            ).collect { update ->
                handleTurnUpdate(update)
            }
        }
    }

    private fun executeEditorActionTurn(
        action: EditorAiAction,
        tab: EditorTabState,
        selection: EditorSelectionInfo?,
        extraInstruction: String,
        provider: AiProviderConfig,
        projectRoot: ProjectRoot?,
    ) {
        streamJob?.cancel()
        streamJob = viewModelScope.launch {
            val session = ensureSession(projectRoot)
            val ws = _uiState.value.workspaceSettings
            val privacyRules = ws.projectPrivacyRules[session.projectKey] ?: ProjectPrivacyRules()
            val input = AiChatContextInput(
                projectRoot = projectRoot,
                activeTab = tab,
                selection = selection,
                selectedChips = setOf(ContextChipType.ACTIVE_FILE),
                privacyRules = privacyRules,
                redactSecrets = ws.secretRedactionEnabled,
            )

            _uiState.update { it.copy(isStreaming = true, stalePatchMessage = null) }
            aiChatUseCase.runEditorAction(
                session = session,
                action = action,
                tab = tab,
                selection = selection,
                extraInstruction = extraInstruction,
                providerConfig = provider,
                modelId = provider.defaultModelId,
                contextInput = input,
            ).collect { update ->
                handleTurnUpdate(update)
            }
        }
    }

    private suspend fun handleTurnUpdate(update: ChatTurnUpdate) {
        val sessionId = _uiState.value.activeSession?.id
        when (update) {
            is ChatTurnUpdate.Streaming -> {
                val base = if (sessionId != null) chatHistoryStore.getMessages(sessionId) else _uiState.value.messages
                val withoutStreaming = base.filterNot { it.id == update.message.id }
                _uiState.update {
                    it.copy(
                        isStreaming = true,
                        messages = withoutStreaming + update.message,
                    )
                }
            }
            is ChatTurnUpdate.Completed -> {
                _uiState.update { state ->
                    val existing = state.messages.filterNot { it.id == update.message.id }
                    state.copy(
                        isStreaming = false,
                        messages = existing + update.message,
                    )
                }
            }
        }
    }

    private suspend fun ensureSession(projectRoot: ProjectRoot?): ChatSession {
        val existing = _uiState.value.activeSession
        if (existing != null) return existing
        val key = projectRoot?.rootUriString ?: "no_project"
        val created = createSessionModel(key)
        chatHistoryStore.upsertSession(created)
        _uiState.update { it.copy(activeSession = created) }
        return created
    }

    private fun requiresCloudConsent(provider: AiProviderConfig): Boolean =
        provider.mode == AiProviderMode.CLOUD && !_uiState.value.workspaceSettings.cloudConsentGranted

    private fun createSessionModel(projectKey: String): ChatSession {
        val now = System.currentTimeMillis()
        return ChatSession(
            id = UUID.randomUUID().toString(),
            projectKey = projectKey,
            title = "AI Chat",
            createdAtMillis = now,
            updatedAtMillis = now,
        )
    }
}
