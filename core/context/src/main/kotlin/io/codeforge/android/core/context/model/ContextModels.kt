package io.codeforge.android.core.context.model

enum class ChunkKind {
    IMPORT,
    CLASS,
    FUNCTION,
    SECTION,
    BLOCK,
}

data class CodeChunk(
    val id: Long = 0L,
    val projectKey: String,
    val filePath: String,
    val fileUriString: String,
    val languageId: String,
    val kind: ChunkKind,
    val symbolName: String?,
    val imports: List<String> = emptyList(),
    val references: List<String> = emptyList(),
    val startLine: Int,
    val endLine: Int,
    val content: String,
    val embedding: FloatArray? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CodeChunk) return false
        return id == other.id &&
            projectKey == other.projectKey &&
            filePath == other.filePath &&
            kind == other.kind &&
            symbolName == other.symbolName &&
            startLine == other.startLine &&
            endLine == other.endLine &&
            content == other.content
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + projectKey.hashCode()
        result = 31 * result + filePath.hashCode()
        result = 31 * result + startLine
        result = 31 * result + endLine
        return result
    }
}

data class IndexedFileRecord(
    val projectKey: String,
    val filePath: String,
    val fileUriString: String,
    val contentHash: String,
    val lastModifiedMillis: Long,
    val sizeBytes: Long,
    val indexedAtMillis: Long,
)

data class IndexStats(
    val projectKey: String = "",
    val indexedFiles: Int = 0,
    val totalChunks: Int = 0,
    val totalBytes: Long = 0L,
    val lastIndexedMillis: Long = 0L,
    val skippedSensitiveFiles: Int = 0,
    val pausedReason: String? = null,
)

enum class ContextQueryIntent {
    ARCHITECTURE_OVERVIEW,
    FIND_DEFINITION,
    FIND_USAGES,
    FILES_TO_CHANGE,
    GENERAL_QA,
}

data class RetrievedChunk(
    val chunk: CodeChunk,
    val score: Double,
    val matchReason: String,
)

data class IncludedContextFile(
    val filePath: String,
    val fileUriString: String,
    val lineRanges: List<IntRange>,
    val estimatedTokens: Int,
    val matchReason: String,
)

data class PackedContext(
    val formattedPromptContext: String,
    val chunks: List<RetrievedChunk>,
    val includedFiles: List<IncludedContextFile>,
    val estimatedTokens: Int,
    val budgetTokens: Int,
    val redactedSecretsCount: Int,
    val usedEmbeddings: Boolean,
)

sealed interface IndexingState {
    data object Idle : IndexingState
    data class Indexing(val processedFiles: Int, val totalFiles: Int, val currentFile: String) : IndexingState
    data class Paused(val reason: String, val stats: IndexStats) : IndexingState
    data class Ready(val stats: IndexStats) : IndexingState
}
