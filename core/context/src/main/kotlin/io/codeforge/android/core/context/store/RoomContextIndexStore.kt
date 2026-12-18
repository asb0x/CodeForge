package io.codeforge.android.core.context.store

import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import io.codeforge.android.core.common.CodeForgeDispatchers
import io.codeforge.android.core.context.model.ChunkKind
import io.codeforge.android.core.context.model.CodeChunk
import io.codeforge.android.core.context.model.IndexStats
import io.codeforge.android.core.context.model.IndexedFileRecord
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomContextIndexStore @Inject constructor(
    private val db: AiContextDatabase,
    private val dispatchers: CodeForgeDispatchers,
) : ContextIndexStore {
    private val dao = db.contextDao()

    override suspend fun getFileRecord(projectKey: String, filePath: String): IndexedFileRecord? =
        withContext(dispatchers.io) {
            dao.getFile(projectKey, filePath)?.toModel()
        }

    override suspend fun getAllFileRecords(projectKey: String): List<IndexedFileRecord> =
        withContext(dispatchers.io) {
            dao.getAllFiles(projectKey).map { it.toModel() }
        }

    override suspend fun replaceFileChunks(record: IndexedFileRecord, chunks: List<CodeChunk>) =
        withContext(dispatchers.io) {
            db.withTransaction {
                val sqlDb = db.openHelper.writableDatabase
                val oldIds = dao.getChunkIdsForFile(record.projectKey, record.filePath)
                if (oldIds.isNotEmpty()) {
                    oldIds.chunked(200).forEach { batch ->
                        val placeholders = batch.joinToString(",") { "?" }
                        sqlDb.execSQL(
                            "DELETE FROM chunk_fts WHERE chunk_id IN ($placeholders)",
                            batch.toTypedArray(),
                        )
                    }
                }
                dao.deleteChunksForFile(record.projectKey, record.filePath)
                dao.upsertFile(record.toEntity())

                if (chunks.isNotEmpty()) {
                    val entities = chunks.map { it.toEntity() }
                    val insertedIds = dao.insertChunks(entities)
                    insertedIds.forEachIndexed { idx, chunkId ->
                        val c = chunks[idx]
                        sqlDb.execSQL(
                            """
                            INSERT INTO chunk_fts(
                                chunk_id, project_key, file_path, symbol_name, imports, references_text, content
                            ) VALUES (?, ?, ?, ?, ?, ?, ?)
                            """.trimIndent(),
                            arrayOf<Any>(
                                chunkId,
                                c.projectKey,
                                c.filePath,
                                c.symbolName.orEmpty(),
                                c.imports.joinToString(" "),
                                c.references.joinToString(" "),
                                c.content,
                            ),
                        )
                    }
                }
            }
        }

    override suspend fun deleteFile(projectKey: String, filePath: String) = withContext(dispatchers.io) {
        db.withTransaction {
            val sqlDb = db.openHelper.writableDatabase
            val oldIds = dao.getChunkIdsForFile(projectKey, filePath)
            oldIds.chunked(200).forEach { batch ->
                val placeholders = batch.joinToString(",") { "?" }
                sqlDb.execSQL(
                    "DELETE FROM chunk_fts WHERE chunk_id IN ($placeholders)",
                    batch.toTypedArray(),
                )
            }
            dao.deleteChunksForFile(projectKey, filePath)
            dao.deleteFile(projectKey, filePath)
        }
    }

    override suspend fun searchFts(projectKey: String, queryTokens: List<String>, limit: Int): List<CodeChunk> =
        withContext(dispatchers.io) {
            val cleanTokens = queryTokens
                .map { it.replace(Regex("[^A-Za-z0-9_.]"), "").trim() }
                .filter { it.length >= 2 }
                .distinct()
            if (cleanTokens.isEmpty()) return@withContext emptyList()

            val ftsExpr = cleanTokens.joinToString(" OR ") { "\"$it\"*" }
            val ids = runCatching {
                dao.searchChunkIdsRaw(
                    SimpleSQLiteQuery(
                        "SELECT chunk_id FROM chunk_fts WHERE project_key = ? AND chunk_fts MATCH ? LIMIT ?",
                        arrayOf<Any>(projectKey, ftsExpr, limit),
                    ),
                )
            }.getOrElse { emptyList() }

            if (ids.isNotEmpty()) {
                val map = dao.getChunksByIds(ids).associateBy { it.id }
                return@withContext ids.mapNotNull { map[it]?.toModel() }
            }

            // Fallback LIKE query if FTS match yields empty
            val first = cleanTokens.first()
            dao.findUsagesLike(projectKey, "%$first%", limit).map { it.toModel() }
        }

    override suspend fun findBySymbol(projectKey: String, symbol: String, limit: Int): List<CodeChunk> =
        withContext(dispatchers.io) {
            val exact = dao.findExactSymbol(projectKey, symbol, limit)
            val fuzzy = if (exact.size < limit) {
                dao.findLikeSymbolOrPath(projectKey, "%$symbol%", limit - exact.size)
            } else {
                emptyList()
            }
            (exact + fuzzy).distinctBy { it.id }.map { it.toModel() }
        }

    override suspend fun findUsages(projectKey: String, identifier: String, limit: Int): List<CodeChunk> =
        withContext(dispatchers.io) {
            dao.findUsagesLike(projectKey, "%$identifier%", limit).map { it.toModel() }
        }

    override suspend fun getOverviewChunks(projectKey: String, limit: Int): List<CodeChunk> =
        withContext(dispatchers.io) {
            dao.getOverviewChunks(projectKey, limit).map { it.toModel() }
        }

    override suspend fun getAllChunks(projectKey: String, limit: Int): List<CodeChunk> =
        withContext(dispatchers.io) {
            dao.getAllChunks(projectKey, limit).map { it.toModel() }
        }

    override suspend fun getStats(projectKey: String): IndexStats = withContext(dispatchers.io) {
        IndexStats(
            projectKey = projectKey,
            indexedFiles = dao.countFiles(projectKey),
            totalChunks = dao.countChunks(projectKey),
            totalBytes = dao.sumIndexedBytes(projectKey),
            lastIndexedMillis = dao.lastIndexedMillis(projectKey),
        )
    }

    override suspend fun clearProject(projectKey: String) = withContext(dispatchers.io) {
        db.withTransaction {
            db.openHelper.writableDatabase.execSQL(
                "DELETE FROM chunk_fts WHERE project_key = ?",
                arrayOf(projectKey),
            )
            dao.clearChunksForProject(projectKey)
            dao.clearFilesForProject(projectKey)
        }
    }

    private fun IndexedFileEntity.toModel() = IndexedFileRecord(
        projectKey = projectKey,
        filePath = filePath,
        fileUriString = fileUriString,
        contentHash = contentHash,
        lastModifiedMillis = lastModifiedMillis,
        sizeBytes = sizeBytes,
        indexedAtMillis = indexedAtMillis,
    )

    private fun IndexedFileRecord.toEntity() = IndexedFileEntity(
        projectKey = projectKey,
        filePath = filePath,
        fileUriString = fileUriString,
        contentHash = contentHash,
        lastModifiedMillis = lastModifiedMillis,
        sizeBytes = sizeBytes,
        indexedAtMillis = indexedAtMillis,
    )

    private fun CodeChunk.toEntity() = CodeChunkEntity(
        id = id,
        projectKey = projectKey,
        filePath = filePath,
        fileUriString = fileUriString,
        languageId = languageId,
        kind = kind.name,
        symbolName = symbolName,
        importsSerialized = imports.joinToString("\n"),
        referencesSerialized = references.joinToString(" "),
        startLine = startLine,
        endLine = endLine,
        content = content,
        embeddingBlob = embedding?.let { encodeFloats(it) },
    )

    private fun CodeChunkEntity.toModel() = CodeChunk(
        id = id,
        projectKey = projectKey,
        filePath = filePath,
        fileUriString = fileUriString,
        languageId = languageId,
        kind = runCatching { ChunkKind.valueOf(kind) }.getOrDefault(ChunkKind.BLOCK),
        symbolName = symbolName,
        imports = importsSerialized.split('\n').filter { it.isNotEmpty() },
        references = referencesSerialized.split(' ').filter { it.isNotEmpty() },
        startLine = startLine,
        endLine = endLine,
        content = content,
        embedding = embeddingBlob?.let { decodeFloats(it) },
    )

    companion object {
        fun encodeFloats(floats: FloatArray): ByteArray {
            val buf = ByteBuffer.allocate(floats.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            floats.forEach { buf.putFloat(it) }
            return buf.array()
        }

        fun decodeFloats(bytes: ByteArray): FloatArray {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val out = FloatArray(bytes.size / 4)
            for (i in out.indices) out[i] = buf.float
            return out
        }
    }
}
