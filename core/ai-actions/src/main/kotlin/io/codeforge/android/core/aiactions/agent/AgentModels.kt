package io.codeforge.android.core.aiactions.agent

import io.codeforge.android.core.ai.security.CommandSpec
import io.codeforge.android.core.aiactions.diff.FilePatchProposal

enum class AgentPhase {
    IDLE,
    UNDERSTANDING,
    PLANNING,
    EXECUTING,
    AWAITING_PATCH_APPROVAL,
    AWAITING_COMMAND_APPROVAL,
    VERIFYING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

data class AgentRunConfig(
    val maxIterations: Int = 6,
    val maxTotalTokens: Int = 40_000,
    val wallClockTimeoutMs: Long = 180_000L,
)

data class AgentActivityEntry(
    val id: String,
    val iteration: Int,
    val phase: AgentPhase,
    val title: String,
    val detail: String,
    val timestampMillis: Long = System.currentTimeMillis(),
)

data class PendingCommandApproval(
    val spec: CommandSpec,
    val exactCommand: String,
    val isDestructive: Boolean,
    val reasons: List<String>,
)

data class AgentRunState(
    val phase: AgentPhase = AgentPhase.IDLE,
    val goal: String = "",
    val planSteps: List<String> = emptyList(),
    val iteration: Int = 0,
    val maxIterations: Int = 6,
    val usedTokens: Int = 0,
    val maxTotalTokens: Int = 40_000,
    val activityLog: List<AgentActivityEntry> = emptyList(),
    val pendingPatch: FilePatchProposal? = null,
    val pendingCommand: PendingCommandApproval? = null,
    val finalSummary: String? = null,
    val errorMessage: String? = null,
)
