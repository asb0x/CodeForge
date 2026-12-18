package io.codeforge.android.core.context.store

import io.codeforge.android.core.context.model.CodeChunk
import io.codeforge.android.core.context.model.IndexStats
import io.codeforge.android.core.context.model.IndexedFileRecord

interface ContextIndexStore {
    suspend fun getFileRecord(projectKey: String, filePath: String): IndexedFileRecord?
    suspend fun getAllFileRecords(projectKey: String): List<IndexedFileRecord>
    suspend fun replaceFileChunks(record: IndexedFileRecord, chunks: List<CodeChunk>)
    suspend fun deleteFile(projectKey: String, filePath: String)
    suspend fun searchFts(projectKey: String, queryTokens: List<String>, limit: Int = 40): List<CodeChunk>
    suspend fun findBySymbol(projectKey: String, symbol: String, limit: Int = 25): List<CodeChunk>
    suspend fun findUsages(projectKey: String, identifier: String, limit: Int = 40): List<CodeChunk>
    suspend fun getOverviewChunks(projectKey: String, limit: Int = 40): List<CodeChunk>
    suspend fun getAllChunks(projectKey: String, limit: Int = 200): List<CodeChunk>
    suspend fun getStats(projectKey: String): IndexStats
    suspend fun clearProject(projectKey: String)
}
