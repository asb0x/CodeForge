package io.codeforge.android.core.context.indexer

import android.content.Context
import android.os.Build
import android.os.FileObserver
import android.os.PowerManager
import dagger.hilt.android.qualifiers.ApplicationContext
import io.codeforge.android.core.ai.device.DeviceResourceInspector
import io.codeforge.android.core.ai.security.ProjectPrivacyRules
import io.codeforge.android.core.ai.security.SensitiveFileFilter
import io.codeforge.android.core.common.AppResult
import io.codeforge.android.core.common.CodeForgeDispatchers
import io.codeforge.android.core.context.chunker.CodeChunker
import io.codeforge.android.core.context.model.IndexStats
import io.codeforge.android.core.context.model.IndexedFileRecord
import io.codeforge.android.core.context.model.IndexingState
import io.codeforge.android.core.context.store.ContextIndexStore
import io.codeforge.android.core.storage.ProjectFileRepository
import io.codeforge.android.core.storage.ProjectNode
import io.codeforge.android.core.storage.ProjectRoot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Incremental background indexer on [CodeForgeDispatchers.io]/[CodeForgeDispatchers.default].
 * Tracks file SHA-256 + mtime, enforces [SensitiveFileFilter] + `.gitignore` + privacy rules,
 * caps file and index sizes, and pauses cleanly under low-memory / power-save / thermal pressure.
 */
@Singleton
class ProjectContextManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val fileRepository: ProjectFileRepository,
    private val store: ContextIndexStore,
    private val resourceInspector: DeviceResourceInspector,
    private val dispatchers: CodeForgeDispatchers,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)
    private val _state = MutableStateFlow<IndexingState>(IndexingState.Idle)
    val state: StateFlow<IndexingState> = _state.asStateFlow()

    private var activeIndexJob: Job? = null
    private var activeObserver: FileObserver? = null
    private var debouncedWatchJob: Job? = null

    fun startIncrementalIndex(
        root: ProjectRoot,
        privacyRules: ProjectPrivacyRules = ProjectPrivacyRules(),
        forceRebuild: Boolean = false,
    ) {
        activeIndexJob?.cancel()
        activeIndexJob = scope.launch {
            indexProject(root, privacyRules, forceRebuild)
        }
        startWatcherIfLocal(root, privacyRules)
    }

    suspend fun indexProject(
        root: ProjectRoot,
        privacyRules: ProjectPrivacyRules = ProjectPrivacyRules(),
        forceRebuild: Boolean = false,
    ): IndexStats = withContext(dispatchers.io) {
        val projectKey = root.rootUriString
        if (forceRebuild) {
            store.clearProject(projectKey)
        }

        val pauseCheck = checkSystemPressure()
        if (pauseCheck != null) {
            val stats = store.getStats(projectKey).copy(pausedReason = pauseCheck)
            _state.value = IndexingState.Paused(pauseCheck, stats)
            return@withContext stats
        }

        val gitignorePatterns = loadGitignore(root)
        val discovered = mutableListOf<ProjectNode>()
        var skippedSensitive = 0

        val queue = ArrayDeque<Pair<String, String>>()
        queue.add(root.rootUriString to "")
        while (queue.isNotEmpty() && discovered.size < MAX_FILES) {
            currentCoroutineContext().ensureActive()
            val (parentUri, relPrefix) = queue.removeFirst()
            val children = (fileRepository.listChildren(parentUri, relPrefix, forceRefresh = false)
                as? AppResult.Success)?.value.orEmpty()

            for (node in children) {
                if (node.isDirectory) {
                    if (node.name !in ignoredDirs && !node.name.startsWith(".git")) {
                        queue.add(node.uriString to node.relativePath)
                    }
                    continue
                }
                val ext = node.name.substringAfterLast('.', "").lowercase()
                if (ext in binaryExtensions || node.sizeBytes > MAX_FILE_BYTES) continue

                val filter = SensitiveFileFilter.evaluate(node.relativePath, gitignorePatterns, privacyRules)
                if (!filter.allowed) {
                    skippedSensitive++
                    continue
                }
                discovered += node
            }
        }

        // Remove stale entries for deleted or newly denied files
        val discoveredPaths = discovered.map { it.relativePath }.toSet()
        val existingRecords = store.getAllFileRecords(projectKey).associateBy { it.filePath }
        for (oldPath in existingRecords.keys) {
            if (oldPath !in discoveredPaths) {
                store.deleteFile(projectKey, oldPath)
            }
        }

        var totalIndexedBytes = 0L
        discovered.forEachIndexed { index, node ->
            currentCoroutineContext().ensureActive()
            checkSystemPressure()?.let { reason ->
                val stats = store.getStats(projectKey).copy(
                    skippedSensitiveFiles = skippedSensitive,
                    pausedReason = reason,
                )
                _state.value = IndexingState.Paused(reason, stats)
                return@withContext stats
            }

            if (totalIndexedBytes >= MAX_INDEX_BYTES) {
                val stats = store.getStats(projectKey).copy(skippedSensitiveFiles = skippedSensitive)
                _state.value = IndexingState.Ready(stats)
                return@withContext stats
            }

            _state.value = IndexingState.Indexing(index + 1, discovered.size, node.relativePath)

            val prev = existingRecords[node.relativePath]
            if (!forceRebuild && prev != null && prev.lastModifiedMillis == node.lastModifiedMillis && prev.sizeBytes == node.sizeBytes) {
                totalIndexedBytes += prev.sizeBytes
                return@forEachIndexed
            }

            val content = (fileRepository.readTextFile(node.uriString, maxBytes = MAX_FILE_BYTES.toInt())
                as? AppResult.Success)?.value ?: return@forEachIndexed
            val hash = sha256(content)
            if (!forceRebuild && prev != null && prev.contentHash == hash) {
                totalIndexedBytes += node.sizeBytes
                return@forEachIndexed
            }

            val chunks = withContext(dispatchers.default) {
                CodeChunker.chunkFile(
                    projectKey = projectKey,
                    filePath = node.relativePath,
                    fileUriString = node.uriString,
                    content = content,
                )
            }
            store.replaceFileChunks(
                record = IndexedFileRecord(
                    projectKey = projectKey,
                    filePath = node.relativePath,
                    fileUriString = node.uriString,
                    contentHash = hash,
                    lastModifiedMillis = node.lastModifiedMillis,
                    sizeBytes = node.sizeBytes,
                    indexedAtMillis = System.currentTimeMillis(),
                ),
                chunks = chunks,
            )
            totalIndexedBytes += content.length.toLong()
        }

        val finalStats = store.getStats(projectKey).copy(skippedSensitiveFiles = skippedSensitive)
        _state.value = IndexingState.Ready(finalStats)
        finalStats
    }

    suspend fun reindexFile(
        root: ProjectRoot,
        relativePath: String,
        fileUriString: String,
        content: String,
        privacyRules: ProjectPrivacyRules = ProjectPrivacyRules(),
    ) = withContext(dispatchers.io) {
        val gitignorePatterns = loadGitignore(root)
        val filter = SensitiveFileFilter.evaluate(relativePath, gitignorePatterns, privacyRules)
        if (!filter.allowed || content.length > MAX_FILE_BYTES) {
            store.deleteFile(root.rootUriString, relativePath)
            return@withContext
        }
        val hash = sha256(content)
        val existing = store.getFileRecord(root.rootUriString, relativePath)
        if (existing?.contentHash == hash) return@withContext

        val chunks = withContext(dispatchers.default) {
            CodeChunker.chunkFile(root.rootUriString, relativePath, fileUriString, content)
        }
        store.replaceFileChunks(
            record = IndexedFileRecord(
                projectKey = root.rootUriString,
                filePath = relativePath,
                fileUriString = fileUriString,
                contentHash = hash,
                lastModifiedMillis = System.currentTimeMillis(),
                sizeBytes = content.length.toLong(),
                indexedAtMillis = System.currentTimeMillis(),
            ),
            chunks = chunks,
        )
        _state.value = IndexingState.Ready(store.getStats(root.rootUriString))
    }

    suspend fun clearIndex(projectKey: String) {
        activeIndexJob?.cancel()
        store.clearProject(projectKey)
        _state.value = IndexingState.Idle
    }

    fun stopWatching() {
        activeObserver?.stopWatching()
        activeObserver = null
        debouncedWatchJob?.cancel()
    }

    @Suppress("DEPRECATION")
    private fun startWatcherIfLocal(root: ProjectRoot, privacyRules: ProjectPrivacyRules) {
        stopWatching()
        val localPath = root.localPath ?: return
        val dir = File(localPath)
        if (!dir.isDirectory) return

        val mask = FileObserver.CLOSE_WRITE or FileObserver.CREATE or FileObserver.DELETE or FileObserver.MOVED_TO
        val observer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            object : FileObserver(dir, mask) {
                override fun onEvent(event: Int, path: String?) {
                    scheduleDebouncedSync(root, privacyRules)
                }
            }
        } else {
            object : FileObserver(dir.absolutePath, mask) {
                override fun onEvent(event: Int, path: String?) {
                    scheduleDebouncedSync(root, privacyRules)
                }
            }
        }
        runCatching {
            observer.startWatching()
            activeObserver = observer
        }
    }

    private fun scheduleDebouncedSync(root: ProjectRoot, privacyRules: ProjectPrivacyRules) {
        debouncedWatchJob?.cancel()
        debouncedWatchJob = scope.launch {
            delay(1500L)
            indexProject(root, privacyRules, forceRebuild = false)
        }
    }

    private suspend fun loadGitignore(root: ProjectRoot): List<String> {
        val children = (fileRepository.listChildren(root.rootUriString, "") as? AppResult.Success)?.value.orEmpty()
        val gitignore = children.firstOrNull { !it.isDirectory && it.name == ".gitignore" } ?: return emptyList()
        val text = (fileRepository.readTextFile(gitignore.uriString, maxBytes = 64 * 1024) as? AppResult.Success)?.value
            ?: return emptyList()
        return SensitiveFileFilter.parseGitignore(text)
    }

    private fun checkSystemPressure(): String? {
        val snap = resourceInspector.snapshot()
        if (snap.lowMemoryState || snap.availableRamMb in 1L..255L) {
            return "Indexing paused: low available memory (${snap.availableRamMb} MB)"
        }
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return null
        if (pm.isPowerSaveMode) {
            return "Indexing paused: Battery Saver active"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        ) {
            return "Indexing paused: device thermal throttling"
        }
        return null
    }

    private fun sha256(text: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val MAX_FILE_BYTES = 512L * 1024L
        private const val MAX_INDEX_BYTES = 32L * 1024L * 1024L
        private const val MAX_FILES = 2500

        private val ignoredDirs = setOf(".git", "build", ".gradle", "node_modules", "__pycache__", ".idea")
        private val binaryExtensions = setOf(
            "png", "jpg", "jpeg", "webp", "gif", "ico", "so", "jar", "apk", "aab",
            "zip", "tar", "gz", "pdf", "ttf", "otf", "woff", "woff2", "class", "dex",
        )
    }
}
