package io.codeforge.android.core.aiactions.diff

import kotlinx.serialization.Serializable

enum class DiffLineType {
    CONTEXT,
    ADD,
    REMOVE,
}

data class DiffLine(
    val type: DiffLineType,
    val content: String,
    val oldLineNumber: Int?,
    val newLineNumber: Int?,
)

data class DiffHunk(
    val id: String,
    val header: String,
    val oldStart: Int,
    val oldCount: Int,
    val newStart: Int,
    val newCount: Int,
    val lines: List<DiffLine>,
    val accepted: Boolean = true,
)

enum class PatchProposalStatus {
    PENDING,
    APPLIED,
    REJECTED,
    STALE,
}

data class FilePatchProposal(
    val id: String,
    val fileUriString: String,
    val relativePath: String,
    val baseSha256: String,
    val originalContent: String,
    val proposedContent: String,
    val hunks: List<DiffHunk>,
    val unifiedDiffText: String,
    val status: PatchProposalStatus = PatchProposalStatus.PENDING,
    val summary: String = "",
) {
    fun toggleHunk(hunkId: String): FilePatchProposal = copy(
        hunks = hunks.map { if (it.id == hunkId) it.copy(accepted = !it.accepted) else it },
    )

    fun setAllHunks(accepted: Boolean): FilePatchProposal = copy(
        hunks = hunks.map { it.copy(accepted = accepted) },
    )
}

@Serializable
data class UndoSnapshot(
    val snapshotId: String,
    val fileUriString: String,
    val relativePath: String,
    val previousContent: String,
    val appliedSha256: String,
    val createdAtMillis: Long,
)
