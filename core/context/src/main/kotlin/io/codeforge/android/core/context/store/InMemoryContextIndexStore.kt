package io.codeforge.android.core.context.store

import io.codeforge.android.core.context.model.ChunkKind
import io.codeforge.android.core.context.model.CodeChunk
import io.codeforge.android.core.context.model.IndexStats
import io.codeforge.android.core.context.model.IndexedFileRecord
import java.util.concurrent.atomic.AtomicLong

/**
 * In-memory [ContextIndexStore] for deterministic JVM unit tests without SQLite/Android instrumentation.
 */
class InMemoryContextIndexStore : ContextIndexStore {
    private val idGen = AtomicLong(1L)
    private val files = linkedMapOf<Pair<String, String>, IndexedFileRecord>()
    private val chunks = mutableListOf<CodeChunk>()

    override suspend fun getFileRecord(projectKey: String, filePath: String): IndexedFileRecord? =
        files[projectKey to filePath]

    override suspend fun getAllFileRecords(projectKey: String): List<IndexedFileRecord> =
        files.entries.filter { it.key.first == projectKey }.map { it.value }

    override suspend fun replaceFileChunks(record: IndexedFileRecord, chunks: List<CodeChunk>) {
        files[record.projectKey to record.filePath] = record
        this.chunks.removeAll { it.projectKey == record.projectKey && it.filePath == record.filePath }
        chunks.forEach { c ->
            this.chunks += c.copy(id = if (c.id == 0L) idGen.getAndIncrement() else c.id)
        }
    }

    override suspend fun deleteFile(projectKey: String, filePath: String) {
        files.remove(projectKey to filePath)
        chunks.removeAll { it.projectKey == projectKey && it.filePath == filePath }
    }

    override suspend fun searchFts(projectKey: String, queryTokens: List<String>, limit: Int): List<CodeChunk> {
        val tokens = queryTokens.map { it.lowercase() }.filter { it.length >= 2 }
        if (tokens.isEmpty()) return emptyList()
        return chunks
            .asSequence()
            .filter { it.projectKey == projectKey }
            .mapNotNull { c ->
                val sym = c.symbolName?.lowercase().orEmpty()
                val path = c.filePath.lowercase()
                val refs = c.references.joinToString(" ").lowercase()
                val body = c.content.lowercase()
                val score = tokens.sumOf { tok ->
                    var s = 0
                    if (tok in sym) s += 5
                    if (tok in path) s += 3
                    if (tok in refs) s += 2
                    if (tok in body) s += 1
                    s
                }
                if (score > 0) c to score else null
            }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
            .toList()
    }

    override suspend fun findBySymbol(projectKey: String, symbol: String, limit: Int): List<CodeChunk> {
        val symLower = symbol.lowercase()
        return chunks.filter {
            it.projectKey == projectKey &&
                (it.symbolName?.lowercase()?.contains(symLower) == true || it.filePath.lowercase().contains(symLower))
        }.take(limit)
    }

    override suspend fun findUsages(projectKey: String, identifier: String, limit: Int): List<CodeChunk> {
        val idLower = identifier.lowercase()
        return chunks.filter {
            it.projectKey == projectKey &&
                (it.references.any { r -> r.lowercase() == idLower } || it.content.lowercase().contains(idLower))
        }.take(limit)
    }

    override suspend fun getOverviewChunks(projectKey: String, limit: Int): List<CodeChunk> =
        chunks.filter {
            it.projectKey == projectKey && it.kind in setOf(ChunkKind.CLASS, ChunkKind.FUNCTION, ChunkKind.IMPORT, ChunkKind.SECTION)
        }.take(limit)

    override suspend fun getAllChunks(projectKey: String, limit: Int): List<CodeChunk> =
        chunks.filter { it.projectKey == projectKey }.take(limit)

    override suspend fun getStats(projectKey: String): IndexStats {
        val projectFiles = getAllFileRecords(projectKey)
        val projectChunks = chunks.filter { it.projectKey == projectKey }
        return IndexStats(
            projectKey = projectKey,
            indexedFiles = projectFiles.size,
            totalChunks = projectChunks.size,
            totalBytes = projectFiles.sumOf { it.sizeBytes },
            lastIndexedMillis = projectFiles.maxOfOrNull { it.indexedAtMillis } ?: 0L,
        )
    }

    override suspend fun clearProject(projectKey: String) {
        files.keys.removeAll { it.first == projectKey }
        chunks.removeAll { it.projectKey == projectKey }
    }
}
