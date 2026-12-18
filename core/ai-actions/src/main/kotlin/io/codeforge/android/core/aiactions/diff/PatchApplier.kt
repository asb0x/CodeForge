package io.codeforge.android.core.aiactions.diff

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.net.URI
import io.codeforge.android.core.ai.security.PathSafetyGuard
import io.codeforge.android.core.common.AppResult
import io.codeforge.android.core.common.CodeForgeDispatchers
import io.codeforge.android.core.storage.ProjectFileRepository
import io.codeforge.android.core.storage.ProjectRoot
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

sealed interface PatchApplyResult {
    data class Applied(
        val updatedContent: String,
        val snapshot: UndoSnapshot,
    ) : PatchApplyResult

    data class Stale(
        val currentSha256: String,
        val expectedSha256: String,
        val message: String,
    ) : PatchApplyResult

    data class Failed(val message: String, val cause: Throwable? = null) : PatchApplyResult
}

/**
 * Applies user-approved [FilePatchProposal] hunks safely:
 * 1. Validates canonical path inside project root (when local POSIX path exists).
 * 2. Verifies current file SHA-256 matches proposal base hash (stale-patch detection).
 * 3. Stores an [UndoSnapshot] in app-private storage before writing.
 * 4. Writes atomically (temp file + atomic move for local files, SAF stream for SAF trees).
 */
@Singleton
class PatchApplier private constructor(
    private val undoDirProvider: () -> File,
    private val fileRepository: ProjectFileRepository,
    private val dispatchers: CodeForgeDispatchers,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        fileRepository: ProjectFileRepository,
        dispatchers: CodeForgeDispatchers,
    ) : this(
        undoDirProvider = { File(context.filesDir, "ai_undo") },
        fileRepository = fileRepository,
        dispatchers = dispatchers,
    )

    internal constructor(
        undoDir: File,
        fileRepository: ProjectFileRepository,
        dispatchers: CodeForgeDispatchers,
    ) : this(
        undoDirProvider = { undoDir },
        fileRepository = fileRepository,
        dispatchers = dispatchers,
    )

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun applyPatch(
        proposal: FilePatchProposal,
        projectRoot: ProjectRoot?,
    ): PatchApplyResult = withContext(dispatchers.io) {
        val accepted = proposal.hunks.filter { it.accepted }
        if (accepted.isEmpty()) {
            return@withContext PatchApplyResult.Failed("No hunks selected to apply")
        }

        val localRootPath = projectRoot?.localPath
        if (localRootPath != null && proposal.relativePath.isNotBlank()) {
            val pathCheck = PathSafetyGuard.resolveInsideRoot(File(localRootPath), proposal.relativePath)
            if (pathCheck is AppResult.Error) {
                return@withContext PatchApplyResult.Failed("Path check failed: ${pathCheck.message}")
            }
        }

        val currentContent = when (val read = fileRepository.readTextFile(proposal.fileUriString)) {
            is AppResult.Success -> read.value
            is AppResult.Error -> return@withContext PatchApplyResult.Failed(
                "Unable to read target file for stale check: ${read.message}",
                read.cause,
            )
        }

        val currentHash = UnifiedDiffEngine.sha256(currentContent)
        if (currentHash != proposal.baseSha256) {
            return@withContext PatchApplyResult.Stale(
                currentSha256 = currentHash,
                expectedSha256 = proposal.baseSha256,
                message = "File '${proposal.relativePath}' changed on disk since this patch was proposed.",
            )
        }

        val updatedContent = UnifiedDiffEngine.applyAcceptedHunks(currentContent, proposal.hunks)
        val snapshot = UndoSnapshot(
            snapshotId = UUID.randomUUID().toString(),
            fileUriString = proposal.fileUriString,
            relativePath = proposal.relativePath,
            previousContent = currentContent,
            appliedSha256 = UnifiedDiffEngine.sha256(updatedContent),
            createdAtMillis = System.currentTimeMillis(),
        )
        saveUndoSnapshot(snapshot)

        val writeRes = writeAtomicOrSaf(proposal.fileUriString, updatedContent)
        when (writeRes) {
            is AppResult.Success -> PatchApplyResult.Applied(updatedContent, snapshot)
            is AppResult.Error -> PatchApplyResult.Failed(writeRes.message, writeRes.cause)
        }
    }

    suspend fun undo(snapshot: UndoSnapshot): AppResult<String> = withContext(dispatchers.io) {
        when (val writeRes = writeAtomicOrSaf(snapshot.fileUriString, snapshot.previousContent)) {
            is AppResult.Success -> {
                File(undoDirProvider(), "${snapshot.snapshotId}.json").delete()
                AppResult.Success(snapshot.previousContent)
            }
            is AppResult.Error -> writeRes
        }
    }

    private suspend fun writeAtomicOrSaf(uriString: String, content: String): AppResult<Unit> {
        val uri = runCatching { URI(uriString) }.getOrNull()
        val filePath = uri?.path
        if (uri != null && uri.scheme == "file" && !filePath.isNullOrBlank()) {
            return runCatching {
                val target = File(filePath)
                target.parentFile?.mkdirs()
                val tmp = File(target.parentFile, ".${target.name}.codeforge_tmp")
                tmp.writeText(content, Charsets.UTF_8)
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            }.recoverCatching {
                // Fallback to non-atomic move if filesystem does not support ATOMIC_MOVE
                val target = File(filePath)
                val tmp = File(target.parentFile, ".${target.name}.codeforge_tmp")
                if (tmp.exists()) {
                    Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                } else {
                    target.writeText(content, Charsets.UTF_8)
                }
            }.fold(
                onSuccess = { AppResult.Success(Unit) },
                onFailure = { AppResult.Error("Atomic write failed: ${it.message}", it) },
            )
        }
        return fileRepository.writeTextFile(uriString, content)
    }

    private fun saveUndoSnapshot(snapshot: UndoSnapshot) {
        val dir = undoDirProvider().apply { mkdirs() }
        File(dir, "${snapshot.snapshotId}.json").writeText(json.encodeToString(snapshot), Charsets.UTF_8)
    }
}
