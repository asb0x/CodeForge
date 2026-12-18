package io.codeforge.android.core.aiactions.chat

import io.codeforge.android.core.ai.model.AiRole
import io.codeforge.android.core.ai.model.AiUsage
import io.codeforge.android.core.aiactions.diff.FilePatchProposal
import io.codeforge.android.core.context.model.IncludedContextFile
import kotlinx.serialization.Serializable

enum class ContextChipType(val label: String) {
    ACTIVE_FILE("Active File"),
    SELECTION("Selection"),
    PROJECT_INDEX("Project"),
}

enum class EditorAiAction(
    val label: String,
    val proposesPatch: Boolean,
) {
    EXPLAIN("Explain", false),
    REFACTOR("Refactor", true),
    GENERATE_DOCS("Generate Docs", true),
    CONVERT_LANGUAGE("Convert Language", true),
    GENERATE_CODE("Generate Code", true),
    ASK("Ask", false),
}

@Serializable
data class ChatSession(
    val id: String,
    val projectKey: String,
    val title: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
)

data class ChatMessageItem(
    val id: String,
    val sessionId: String,
    val role: AiRole,
    val content: String,
    val thinkingContent: String = "",
    val badgeLabel: String? = null,
    val isCloud: Boolean = false,
    val modelId: String? = null,
    val usage: AiUsage? = null,
    val includedFiles: List<IncludedContextFile> = emptyList(),
    val degradedFeatures: List<String> = emptyList(),
    val patchProposal: FilePatchProposal? = null,
    val isStreaming: Boolean = false,
    val errorMessage: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
)
