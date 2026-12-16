package io.codeforge.android.core.storage

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import io.codeforge.android.core.common.CodeForgeDispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persists unsaved file buffers and per-file undo/redo stacks in app-private storage so drafts
 * survive activity recreation and process death.
 */
@Singleton
class DraftStorage @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dispatchers: CodeForgeDispatchers,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val draftsDir: File
        get() = File(context.filesDir, "drafts").apply { mkdirs() }

    suspend fun saveDraft(snapshot: FileDraftSnapshot) = withContext(dispatchers.io) {
        val file = File(draftsDir, keyFor(snapshot.uriString) + ".json")
        file.writeText(json.encodeToString(snapshot), Charsets.UTF_8)
    }

    suspend fun loadDraft(uriString: String): FileDraftSnapshot? = withContext(dispatchers.io) {
        val file = File(draftsDir, keyFor(uriString) + ".json")
        if (!file.exists()) return@withContext null
        runCatching {
            json.decodeFromString<FileDraftSnapshot>(file.readText(Charsets.UTF_8))
        }.getOrNull()
    }

    suspend fun clearDraft(uriString: String) = withContext(dispatchers.io) {
        File(draftsDir, keyFor(uriString) + ".json").delete()
    }

    private fun keyFor(uriString: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(uriString.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }
}
