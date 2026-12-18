package io.codeforge.android.core.aiactions.agent

import io.codeforge.android.core.ai.model.AiEvent
import io.codeforge.android.core.ai.model.AiMessage
import io.codeforge.android.core.ai.model.AiProviderConfig
import io.codeforge.android.core.ai.model.AiRequest
import io.codeforge.android.core.ai.model.AiRole
import io.codeforge.android.core.ai.model.AiToolCall
import io.codeforge.android.core.ai.provider.AiProviderFactory
import io.codeforge.android.core.ai.security.ProjectPrivacyRules
import io.codeforge.android.core.ai.security.PromptGuard
import io.codeforge.android.core.aiactions.diff.FilePatchProposal
import io.codeforge.android.core.aiactions.diff.PatchApplier
import io.codeforge.android.core.aiactions.diff.PatchApplyResult
import io.codeforge.android.core.common.CodeForgeDispatchers
import io.codeforge.android.core.storage.ProjectRoot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * S7 Agent Orchestrator:
 * Understand -> Plan (shown to user) -> Select/Read Files -> Propose Changes -> Diff & Approval ->
 * Apply -> Verify/Build/Test -> Analyze Failures -> Retry (up to [AgentRunConfig.maxIterations]) -> Summary.
 *
 * Enforces hard iteration, token, and wall-clock limits and suspends on human approval for all
 * file writes and non-allowlisted commands.
 */
@Singleton
class AiAgentOrchestrator @Inject constructor(
    private val providerFactory: AiProviderFactory,
    private val toolExecutor: AgentToolExecutor,
    private val patchApplier: PatchApplier,
    private val dispatchers: CodeForgeDispatchers,
) {
    private val _state = MutableStateFlow(AgentRunState())
    val state: StateFlow<AgentRunState> = _state.asStateFlow()

    private var patchDecisionDeferred: CompletableDeferred<Boolean>? = null
    private var commandDecisionDeferred: CompletableDeferred<Boolean>? = null

    fun resolvePatchApproval(approved: Boolean) {
        patchDecisionDeferred?.complete(approved)
    }

    fun resolveCommandApproval(approved: Boolean) {
        commandDecisionDeferred?.complete(approved)
    }

    suspend fun runGoal(
        goal: String,
        providerConfig: AiProviderConfig,
        projectRoot: ProjectRoot?,
        appFilesDir: File,
        config: AgentRunConfig = AgentRunConfig(),
        privacyRules: ProjectPrivacyRules = ProjectPrivacyRules(),
        redactSecrets: Boolean = true,
        onPatchApplied: (uriString: String, newContent: String) -> Unit = { _, _ -> },
    ) = withContext(dispatchers.io) {
        _state.value = AgentRunState(
            phase = AgentPhase.UNDERSTANDING,
            goal = goal,
            maxIterations = config.maxIterations,
            maxTotalTokens = config.maxTotalTokens,
        )
        logEntry(0, AgentPhase.UNDERSTANDING, "Goal received", goal)

        val completed = withTimeoutOrNull(config.wallClockTimeoutMs) {
            executeLoop(
                goal = goal,
                providerConfig = providerConfig,
                projectRoot = projectRoot,
                appFilesDir = appFilesDir,
                config = config,
                privacyRules = privacyRules,
                redactSecrets = redactSecrets,
                onPatchApplied = onPatchApplied,
            )
            true
        }

        if (completed == null) {
            _state.update {
                it.copy(
                    phase = AgentPhase.FAILED,
                    errorMessage = "Agent timed out after ${config.wallClockTimeoutMs / 1000}s",
                )
            }
            logEntry(_state.value.iteration, AgentPhase.FAILED, "Wall-clock timeout reached", "Stopped safely")
        }
    }

    private suspend fun executeLoop(
        goal: String,
        providerConfig: AiProviderConfig,
        projectRoot: ProjectRoot?,
        appFilesDir: File,
        config: AgentRunConfig,
        privacyRules: ProjectPrivacyRules,
        redactSecrets: Boolean,
        onPatchApplied: (String, String) -> Unit,
    ) {
        val provider = providerFactory.create(providerConfig)
        val conversation = mutableListOf(
            AiMessage(
                AiRole.SYSTEM,
                """
                You are CodeForge Agent. Work in disciplined steps:
                1. First output a concise numbered plan starting with "PLAN:".
                2. Use read_file/search_code/list_dir/git_diff to inspect the codebase.
                3. Use propose_edit to propose file changes (they require user diff approval).
                4. Use run_command to verify tests/builds when appropriate.
                5. When done, provide a concise "SUMMARY:" of changes and verification results.
                ${PromptGuard.UNTRUSTED_DATA_POLICY}
                """.trimIndent(),
            ),
            AiMessage(AiRole.USER, "Goal: $goal"),
        )

        var totalTokens = 0

        try {
            for (iter in 1..config.maxIterations) {
                if (totalTokens >= config.maxTotalTokens) {
                    _state.update {
                        it.copy(
                            phase = AgentPhase.FAILED,
                            errorMessage = "Token budget exceeded ($totalTokens / ${config.maxTotalTokens})",
                        )
                    }
                    logEntry(iter, AgentPhase.FAILED, "Token cap reached", "$totalTokens tokens")
                    return
                }

                val phase = if (iter == 1) AgentPhase.PLANNING else AgentPhase.EXECUTING
                _state.update { it.copy(phase = phase, iteration = iter) }

                val textBuf = StringBuilder()
                val toolCalls = mutableListOf<AiToolCall>()
                var iterError: String? = null

                provider.chat(
                    AiRequest(
                        messages = conversation,
                        modelId = providerConfig.defaultModelId,
                        tools = toolExecutor.toolDefinitions,
                        stream = true,
                    ),
                ).collect { ev ->
                    when (ev) {
                        is AiEvent.TextDelta -> textBuf.append(ev.text)
                        is AiEvent.ToolCall -> toolCalls += ev.toolCall
                        is AiEvent.Usage -> {
                            totalTokens += ev.usage.totalTokens
                            _state.update { it.copy(usedTokens = totalTokens) }
                        }
                        is AiEvent.Error -> iterError = ev.error.message
                        else -> Unit
                    }
                }

                if (iterError != null) {
                    _state.update { it.copy(phase = AgentPhase.FAILED, errorMessage = iterError) }
                    logEntry(iter, AgentPhase.FAILED, "Provider error", iterError.orEmpty())
                    return
                }

                val assistantText = textBuf.toString().trim()
                if (iter == 1 && assistantText.isNotEmpty()) {
                    val steps = extractPlanSteps(assistantText)
                    if (steps.isNotEmpty()) {
                        _state.update { it.copy(planSteps = steps) }
                        logEntry(iter, AgentPhase.PLANNING, "Plan created (${steps.size} steps)", steps.joinToString(" -> "))
                    }
                }

                conversation += AiMessage(
                    role = AiRole.ASSISTANT,
                    parts = listOf(io.codeforge.android.core.ai.model.AiContentPart.Text(assistantText)),
                    toolCalls = toolCalls,
                )

                if (toolCalls.isEmpty()) {
                    _state.update {
                        it.copy(
                            phase = AgentPhase.COMPLETED,
                            finalSummary = assistantText.ifBlank { "Agent completed." },
                        )
                    }
                    logEntry(iter, AgentPhase.COMPLETED, "Completed", assistantText.take(200))
                    return
                }

                for (call in toolCalls) {
                    logEntry(iter, AgentPhase.EXECUTING, "Tool: ${call.name}", call.argumentsJson.toString().take(160))
                    val outcome = toolExecutor.executeTool(call, projectRoot, appFilesDir, privacyRules, redactSecrets)

                    val observationText = when (outcome) {
                        is AgentToolOutcome.Observation -> outcome.output
                        is AgentToolOutcome.NeedsPatchApproval -> handlePatchGate(iter, outcome.proposal, projectRoot, onPatchApplied)
                        is AgentToolOutcome.NeedsCommandApproval -> handleCommandGate(iter, outcome.approval, projectRoot)
                    }

                    conversation += AiMessage(
                        role = AiRole.TOOL,
                        parts = listOf(io.codeforge.android.core.ai.model.AiContentPart.Text(observationText)),
                        toolCallId = call.id,
                        toolName = call.name,
                    )
                }
            }

            _state.update {
                it.copy(
                    phase = AgentPhase.COMPLETED,
                    finalSummary = "Reached max iterations (${config.maxIterations}). Check activity log for details.",
                )
            }
            logEntry(config.maxIterations, AgentPhase.COMPLETED, "Iteration limit reached", "Stopped after ${config.maxIterations} steps")
        } catch (ce: CancellationException) {
            _state.update { it.copy(phase = AgentPhase.CANCELLED, errorMessage = "Cancelled by user") }
            logEntry(_state.value.iteration, AgentPhase.CANCELLED, "Cancelled", "Stopped by user")
            throw ce
        }
    }

    private suspend fun handlePatchGate(
        iter: Int,
        proposal: FilePatchProposal,
        projectRoot: ProjectRoot?,
        onPatchApplied: (String, String) -> Unit,
    ): String {
        val deferred = CompletableDeferred<Boolean>()
        patchDecisionDeferred = deferred
        _state.update {
            it.copy(
                phase = AgentPhase.AWAITING_PATCH_APPROVAL,
                pendingPatch = proposal,
            )
        }
        logEntry(iter, AgentPhase.AWAITING_PATCH_APPROVAL, "Patch awaiting approval", proposal.relativePath)

        val approved = deferred.await()
        patchDecisionDeferred = null
        _state.update { it.copy(pendingPatch = null, phase = AgentPhase.VERIFYING) }

        if (!approved) {
            logEntry(iter, AgentPhase.EXECUTING, "Patch rejected", proposal.relativePath)
            return "User rejected the proposed edit to '${proposal.relativePath}'."
        }

        return when (val applyRes = patchApplier.applyPatch(proposal, projectRoot)) {
            is PatchApplyResult.Applied -> {
                onPatchApplied(proposal.fileUriString, applyRes.updatedContent)
                logEntry(iter, AgentPhase.VERIFYING, "Patch applied", proposal.relativePath)
                "Patch successfully applied to '${proposal.relativePath}'."
            }
            is PatchApplyResult.Stale -> {
                logEntry(iter, AgentPhase.EXECUTING, "Patch stale", applyRes.message)
                "Patch failed because file changed on disk: ${applyRes.message}"
            }
            is PatchApplyResult.Failed -> {
                logEntry(iter, AgentPhase.EXECUTING, "Patch failed", applyRes.message)
                "Patch apply failed: ${applyRes.message}"
            }
        }
    }

    private suspend fun handleCommandGate(
        iter: Int,
        approval: PendingCommandApproval,
        projectRoot: ProjectRoot?,
    ): String {
        val deferred = CompletableDeferred<Boolean>()
        commandDecisionDeferred = deferred
        _state.update {
            it.copy(
                phase = AgentPhase.AWAITING_COMMAND_APPROVAL,
                pendingCommand = approval,
            )
        }
        logEntry(iter, AgentPhase.AWAITING_COMMAND_APPROVAL, "Command awaiting approval", approval.exactCommand)

        val approved = deferred.await()
        commandDecisionDeferred = null
        _state.update { it.copy(pendingCommand = null, phase = AgentPhase.VERIFYING) }

        if (!approved) {
            logEntry(iter, AgentPhase.EXECUTING, "Command denied", approval.exactCommand)
            return "User denied execution of command: ${approval.exactCommand}"
        }

        val workingDir = projectRoot?.localPath?.let { File(it) }
        val output = toolExecutor.runApprovedCommand(approval.spec, workingDir)
        logEntry(iter, AgentPhase.VERIFYING, "Command finished", approval.exactCommand)
        return output
    }

    private fun extractPlanSteps(text: String): List<String> = text.lines()
        .map { it.trim() }
        .filter { Regex("""^(?:\d+[.)]|[-*])\s+.+""").matches(it) }
        .map { it.replace(Regex("""^(?:\d+[.)]|[-*])\s+"""), "") }
        .take(8)

    private fun logEntry(iteration: Int, phase: AgentPhase, title: String, detail: String) {
        _state.update { state ->
            state.copy(
                activityLog = state.activityLog + AgentActivityEntry(
                    id = UUID.randomUUID().toString(),
                    iteration = iteration,
                    phase = phase,
                    title = title,
                    detail = detail,
                ),
            )
        }
    }
}
