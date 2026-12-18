package io.codeforge.android.core.context.store

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQuery

@Entity(
    tableName = "indexed_files",
    primaryKeys = ["projectKey", "filePath"],
)
data class IndexedFileEntity(
    val projectKey: String,
    val filePath: String,
    val fileUriString: String,
    val contentHash: String,
    val lastModifiedMillis: Long,
    val sizeBytes: Long,
    val indexedAtMillis: Long,
)

@Entity(
    tableName = "code_chunks",
    indices = [
        Index("projectKey"),
        Index(value = ["projectKey", "filePath"]),
        Index(value = ["projectKey", "symbolName"]),
    ],
)
data class CodeChunkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val projectKey: String,
    val filePath: String,
    val fileUriString: String,
    val languageId: String,
    val kind: String,
    val symbolName: String?,
    val importsSerialized: String,
    val referencesSerialized: String,
    val startLine: Int,
    val endLine: Int,
    val content: String,
    val embeddingBlob: ByteArray? = null,
) {
    override fun equals(other: Any?): Boolean = (this === other) || (other is CodeChunkEntity && id == other.id && filePath == other.filePath && startLine == other.startLine)
    override fun hashCode(): Int = id.hashCode()
}

@Dao
interface ContextDao {
    @Query("SELECT * FROM indexed_files WHERE projectKey = :projectKey AND filePath = :filePath LIMIT 1")
    suspend fun getFile(projectKey: String, filePath: String): IndexedFileEntity?

    @Query("SELECT * FROM indexed_files WHERE projectKey = :projectKey")
    suspend fun getAllFiles(projectKey: String): List<IndexedFileEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFile(entity: IndexedFileEntity)

    @Query("DELETE FROM indexed_files WHERE projectKey = :projectKey AND filePath = :filePath")
    suspend fun deleteFile(projectKey: String, filePath: String)

    @Query("SELECT id FROM code_chunks WHERE projectKey = :projectKey AND filePath = :filePath")
    suspend fun getChunkIdsForFile(projectKey: String, filePath: String): List<Long>

    @Query("DELETE FROM code_chunks WHERE projectKey = :projectKey AND filePath = :filePath")
    suspend fun deleteChunksForFile(projectKey: String, filePath: String)

    @Insert
    suspend fun insertChunks(chunks: List<CodeChunkEntity>): List<Long>

    @Query("SELECT * FROM code_chunks WHERE id IN (:ids)")
    suspend fun getChunksByIds(ids: List<Long>): List<CodeChunkEntity>

    @Query("SELECT * FROM code_chunks WHERE projectKey = :projectKey AND LOWER(symbolName) = LOWER(:symbol) LIMIT :limit")
    suspend fun findExactSymbol(projectKey: String, symbol: String, limit: Int): List<CodeChunkEntity>

    @Query("SELECT * FROM code_chunks WHERE projectKey = :projectKey AND (symbolName LIKE :pattern OR filePath LIKE :pattern) LIMIT :limit")
    suspend fun findLikeSymbolOrPath(projectKey: String, pattern: String, limit: Int): List<CodeChunkEntity>

    @Query("SELECT * FROM code_chunks WHERE projectKey = :projectKey AND (referencesSerialized LIKE :pattern OR content LIKE :pattern) LIMIT :limit")
    suspend fun findUsagesLike(projectKey: String, pattern: String, limit: Int): List<CodeChunkEntity>

    @Query("SELECT * FROM code_chunks WHERE projectKey = :projectKey AND kind IN ('CLASS', 'FUNCTION', 'IMPORT', 'SECTION') ORDER BY filePath ASC, startLine ASC LIMIT :limit")
    suspend fun getOverviewChunks(projectKey: String, limit: Int): List<CodeChunkEntity>

    @Query("SELECT * FROM code_chunks WHERE projectKey = :projectKey LIMIT :limit")
    suspend fun getAllChunks(projectKey: String, limit: Int): List<CodeChunkEntity>

    @Query("SELECT COUNT(*) FROM indexed_files WHERE projectKey = :projectKey")
    suspend fun countFiles(projectKey: String): Int

    @Query("SELECT COUNT(*) FROM code_chunks WHERE projectKey = :projectKey")
    suspend fun countChunks(projectKey: String): Int

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM indexed_files WHERE projectKey = :projectKey")
    suspend fun sumIndexedBytes(projectKey: String): Long

    @Query("SELECT COALESCE(MAX(indexedAtMillis), 0) FROM indexed_files WHERE projectKey = :projectKey")
    suspend fun lastIndexedMillis(projectKey: String): Long

    @Query("DELETE FROM indexed_files WHERE projectKey = :projectKey")
    suspend fun clearFilesForProject(projectKey: String)

    @Query("DELETE FROM code_chunks WHERE projectKey = :projectKey")
    suspend fun clearChunksForProject(projectKey: String)

    @RawQuery
    suspend fun searchChunkIdsRaw(query: SupportSQLiteQuery): List<Long>
}

@Database(
    entities = [IndexedFileEntity::class, CodeChunkEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class AiContextDatabase : RoomDatabase() {
    abstract fun contextDao(): ContextDao

    companion object {
        fun ensureFtsTable(db: SupportSQLiteDatabase) {
            val fts5Ok = runCatching {
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS chunk_fts USING fts5(
                        chunk_id UNINDEXED,
                        project_key UNINDEXED,
                        file_path,
                        symbol_name,
                        imports,
                        references_text,
                        content
                    )
                    """.trimIndent(),
                )
            }.isSuccess
            if (!fts5Ok) {
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS chunk_fts USING fts4(
                        chunk_id,
                        project_key,
                        file_path,
                        symbol_name,
                        imports,
                        references_text,
                        content
                    )
                    """.trimIndent(),
                )
            }
        }
    }
}
