package io.codeforge.android.core.storage

import io.codeforge.android.core.common.AppResult
import io.codeforge.android.core.common.CodeForgeDispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Cancellable coroutine-based project search streaming [SearchMatch] hits incrementally.
 */
@Singleton
class ProjectSearchEngine @Inject constructor(
    private val fileRepository: ProjectFileRepository,
    private val dispatchers: CodeForgeDispatchers,
) {
    private val ignoredDirs = setOf(".git", "build", ".gradle", "node_modules", "__pycache__")
    private val binaryExtensions = setOf(
        "png", "jpg", "jpeg", "webp", "gif", "ico", "so", "jar", "apk", "aab", "zip", "pdf", "ttf", "otf",
    )

    fun search(
        root: ProjectRoot,
        query: String,
        useRegex: Boolean = false,
        caseSensitive: Boolean = false,
        maxResults: Int = 500,
    ): Flow<SearchMatch> = flow {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@flow

        val regex = if (useRegex) {
            val opts = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
            runCatching { Regex(trimmed, opts) }.getOrNull() ?: return@flow
        } else {
            null
        }

        var emitted = 0
        val queue = ArrayDeque<Pair<String, String>>()
        queue.add(root.rootUriString to "")

        while (queue.isNotEmpty() && emitted < maxResults) {
            currentCoroutineContext().ensureActive()
            val (parentUri, relPrefix) = queue.removeFirst()
            val children = (fileRepository.listChildren(parentUri, relPrefix) as? AppResult.Success)
                ?.value.orEmpty()

            for (node in children) {
                currentCoroutineContext().ensureActive()
                if (node.isDirectory) {
                    if (node.name !in ignoredDirs) {
                        queue.add(node.uriString to node.relativePath)
                    }
                    continue
                }
                val ext = node.name.substringAfterLast('.', "").lowercase()
                if (ext in binaryExtensions || node.sizeBytes > 1024 * 1024) continue

                val text = (fileRepository.readTextFile(node.uriString, maxBytes = 1024 * 1024)
                    as? AppResult.Success)?.value ?: continue
                val lines = text.lineSequence()
                var lineIndex = 0
                for (line in lines) {
                    lineIndex++
                    val col = if (regex != null) {
                        regex.find(line)?.range?.first?.plus(1)
                    } else {
                        val idx = line.indexOf(trimmed, ignoreCase = !caseSensitive)
                        if (idx >= 0) idx + 1 else null
                    }
                    if (col != null) {
                        emit(
                            SearchMatch(
                                file = node,
                                lineNumber = lineIndex,
                                column = col,
                                linePreview = line.trim().take(180),
                            ),
                        )
                        emitted++
                        if (emitted >= maxResults) return@flow
                    }
                }
            }
        }
    }.flowOn(dispatchers.io)
}
