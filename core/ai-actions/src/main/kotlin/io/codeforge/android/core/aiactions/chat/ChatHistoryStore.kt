package io.codeforge.android.core.aiactions.chat

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import io.codeforge.android.core.ai.model.AiRole
import io.codeforge.android.core.ai.model.AiUsage
import io.codeforge.android.core.common.CodeForgeDispatchers
import io.codeforge.android.core.context.model.IncludedContextFile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

interface ChatHistoryStore {
    fun observeSessions(projectKey: String): Flow<List<ChatSession>>
    fun observeMessages(sessionId: String): Flow<List<ChatMessageItem>>
    suspend fun upsertSession(session: ChatSession)
    suspend fun upsertMessage(message: ChatMessageItem)
    suspend fun getMessages(sessionId: String): List<ChatMessageItem>
    suspend fun deleteSession(sessionId: String)
}

@Entity(tableName = "ai_chat_sessions")
data class ChatSessionEntity(
    @PrimaryKey val id: String,
    val projectKey: String,
    val title: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
)

@Entity(
    tableName = "ai_chat_messages",
    indices = [Index("sessionId")],
)
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val role: String,
    val content: String,
    val thinkingContent: String,
    val badgeLabel: String?,
    val isCloud: Boolean,
    val modelId: String?,
    val promptTokens: Int?,
    val completionTokens: Int?,
    val includedFilesJson: String,
    val degradedFeaturesJson: String,
    val errorMessage: String?,
    val createdAtMillis: Long,
)

@Dao
interface ChatHistoryDao {
    @Query("SELECT * FROM ai_chat_sessions WHERE projectKey = :projectKey ORDER BY updatedAtMillis DESC")
    fun observeSessions(projectKey: String): Flow<List<ChatSessionEntity>>

    @Query("SELECT * FROM ai_chat_messages WHERE sessionId = :sessionId ORDER BY createdAtMillis ASC")
    fun observeMessages(sessionId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM ai_chat_messages WHERE sessionId = :sessionId ORDER BY createdAtMillis ASC")
    suspend fun getMessages(sessionId: String): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(entity: ChatSessionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMessage(entity: ChatMessageEntity)

    @Query("DELETE FROM ai_chat_messages WHERE sessionId = :sessionId")
    suspend fun deleteMessagesForSession(sessionId: String)

    @Query("DELETE FROM ai_chat_sessions WHERE id = :sessionId")
    suspend fun deleteSession(sessionId: String)
}

@Database(
    entities = [ChatSessionEntity::class, ChatMessageEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class AiChatDatabase : RoomDatabase() {
    abstract fun chatHistoryDao(): ChatHistoryDao
}

@Serializable
private data class SerializedIncludedFile(
    val filePath: String,
    val fileUriString: String,
    val ranges: List<Pair<Int, Int>>,
    val estimatedTokens: Int,
    val matchReason: String,
)

@Singleton
class RoomChatHistoryStore @Inject constructor(
    db: AiChatDatabase,
    private val dispatchers: CodeForgeDispatchers,
) : ChatHistoryStore {
    private val dao = db.chatHistoryDao()
    private val json = Json { ignoreUnknownKeys = true }

    override fun observeSessions(projectKey: String): Flow<List<ChatSession>> =
        dao.observeSessions(projectKey).map { list ->
            list.map { ChatSession(it.id, it.projectKey, it.title, it.createdAtMillis, it.updatedAtMillis) }
        }

    override fun observeMessages(sessionId: String): Flow<List<ChatMessageItem>> =
        dao.observeMessages(sessionId).map { list -> list.map { it.toModel() } }

    override suspend fun upsertSession(session: ChatSession) = withContext(dispatchers.io) {
        dao.upsertSession(
            ChatSessionEntity(
                id = session.id,
                projectKey = session.projectKey,
                title = session.title,
                createdAtMillis = session.createdAtMillis,
                updatedAtMillis = session.updatedAtMillis,
            ),
        )
    }

    override suspend fun upsertMessage(message: ChatMessageItem) = withContext(dispatchers.io) {
        val filesJson = json.encodeToString(
            message.includedFiles.map { f ->
                SerializedIncludedFile(
                    filePath = f.filePath,
                    fileUriString = f.fileUriString,
                    ranges = f.lineRanges.map { it.first to it.last },
                    estimatedTokens = f.estimatedTokens,
                    matchReason = f.matchReason,
                )
            },
        )
        dao.upsertMessage(
            ChatMessageEntity(
                id = message.id,
                sessionId = message.sessionId,
                role = message.role.name,
                content = message.content,
                thinkingContent = message.thinkingContent,
                badgeLabel = message.badgeLabel,
                isCloud = message.isCloud,
                modelId = message.modelId,
                promptTokens = message.usage?.promptTokens,
                completionTokens = message.usage?.completionTokens,
                includedFilesJson = filesJson,
                degradedFeaturesJson = json.encodeToString(message.degradedFeatures),
                errorMessage = message.errorMessage,
                createdAtMillis = message.createdAtMillis,
            ),
        )
    }

    override suspend fun getMessages(sessionId: String): List<ChatMessageItem> =
        withContext(dispatchers.io) {
            dao.getMessages(sessionId).map { it.toModel() }
        }

    override suspend fun deleteSession(sessionId: String) = withContext(dispatchers.io) {
        dao.deleteMessagesForSession(sessionId)
        dao.deleteSession(sessionId)
    }

    private fun ChatMessageEntity.toModel(): ChatMessageItem {
        val included = runCatching {
            json.decodeFromString<List<SerializedIncludedFile>>(includedFilesJson).map {
                IncludedContextFile(
                    filePath = it.filePath,
                    fileUriString = it.fileUriString,
                    lineRanges = it.ranges.map { (s, e) -> s..e },
                    estimatedTokens = it.estimatedTokens,
                    matchReason = it.matchReason,
                )
            }
        }.getOrDefault(emptyList())
        val degraded = runCatching {
            json.decodeFromString<List<String>>(degradedFeaturesJson)
        }.getOrDefault(emptyList())
        val usage = if (promptTokens != null && completionTokens != null) {
            AiUsage(promptTokens, completionTokens)
        } else {
            null
        }
        return ChatMessageItem(
            id = id,
            sessionId = sessionId,
            role = runCatching { AiRole.valueOf(role) }.getOrDefault(AiRole.ASSISTANT),
            content = content,
            thinkingContent = thinkingContent,
            badgeLabel = badgeLabel,
            isCloud = isCloud,
            modelId = modelId,
            usage = usage,
            includedFiles = included,
            degradedFeatures = degraded,
            errorMessage = errorMessage,
            createdAtMillis = createdAtMillis,
        )
    }
}

class InMemoryChatHistoryStore : ChatHistoryStore {
    private val sessions = MutableStateFlow<List<ChatSession>>(emptyList())
    private val messages = MutableStateFlow<List<ChatMessageItem>>(emptyList())

    override fun observeSessions(projectKey: String): Flow<List<ChatSession>> =
        sessions.map { list -> list.filter { it.projectKey == projectKey }.sortedByDescending { it.updatedAtMillis } }

    override fun observeMessages(sessionId: String): Flow<List<ChatMessageItem>> =
        messages.map { list -> list.filter { it.sessionId == sessionId }.sortedBy { it.createdAtMillis } }

    override suspend fun upsertSession(session: ChatSession) {
        sessions.value = sessions.value.filterNot { it.id == session.id } + session
    }

    override suspend fun upsertMessage(message: ChatMessageItem) {
        messages.value = messages.value.filterNot { it.id == message.id } + message
    }

    override suspend fun getMessages(sessionId: String): List<ChatMessageItem> =
        messages.value.filter { it.sessionId == sessionId }.sortedBy { it.createdAtMillis }

    override suspend fun deleteSession(sessionId: String) {
        sessions.value = sessions.value.filterNot { it.id == sessionId }
        messages.value = messages.value.filterNot { it.sessionId == sessionId }
    }
}
