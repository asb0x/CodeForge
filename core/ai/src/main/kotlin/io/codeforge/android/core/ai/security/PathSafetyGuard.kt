package io.codeforge.android.core.ai.security

import io.codeforge.android.core.common.AppResult
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * Resolves paths against a project root canonically and blocks path traversal (`..`),
 * absolute paths outside the root, null bytes, and symlink escapes.
 */
object PathSafetyGuard {
    fun resolveInsideRoot(projectRoot: File, untrustedPath: String): AppResult<File> {
        val raw = untrustedPath.trim()
        if (raw.isEmpty()) {
            return AppResult.Error("Path cannot be empty")
        }
        if ('\u0000' in raw) {
            return AppResult.Error("Null byte in path is not permitted")
        }

        val normalizedInput = raw.replace('\\', '/')
        val rootCanonical = runCatching { projectRoot.canonicalFile }.getOrElse { err ->
            return AppResult.Error("Unable to resolve project root: ${err.message}", err)
        }
        val rootRealPath = runCatching { rootCanonical.toPath().toRealPath() }.getOrElse {
            rootCanonical.toPath()
        }

        val candidate = File(normalizedInput).let { f ->
            if (f.isAbsolute) f else File(rootCanonical, normalizedInput)
        }

        // Check every path segment for traversal or symlinks pointing outside the project root
        val canonicalCandidate = runCatching { candidate.canonicalFile }.getOrElse { err ->
            return AppResult.Error("Invalid path '$untrustedPath': ${err.message}", err)
        }
        val candidatePath = canonicalCandidate.toPath()

        if (!isInsideRoot(rootRealPath, candidatePath) || !isInsideRoot(rootCanonical.toPath(), candidatePath)) {
            return AppResult.Error("Path escapes project root: '$untrustedPath'")
        }

        // Verify no intermediate existing symlink escapes the root
        var cursor: File? = candidate
        while (cursor != null && cursor != rootCanonical) {
            val p = cursor.toPath()
            if (Files.exists(p, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(p)) {
                val resolvedLink = runCatching { p.toRealPath() }.getOrNull()
                    ?: return AppResult.Error("Unresolvable symlink in path: '$untrustedPath'")
                if (!isInsideRoot(rootRealPath, resolvedLink)) {
                    return AppResult.Error("Symlink target escapes project root: '$untrustedPath'")
                }
            }
            cursor = cursor.parentFile
        }

        return AppResult.Success(canonicalCandidate)
    }

    fun relativePathInsideRoot(projectRoot: File, resolvedFile: File): AppResult<String> {
        val rootCanonical = runCatching { projectRoot.canonicalFile }.getOrElse {
            return AppResult.Error("Invalid project root", it)
        }
        val targetCanonical = runCatching { resolvedFile.canonicalFile }.getOrElse {
            return AppResult.Error("Invalid target file", it)
        }
        if (!isInsideRoot(rootCanonical.toPath(), targetCanonical.toPath())) {
            return AppResult.Error("Target file is outside project root")
        }
        val rel = targetCanonical.relativeTo(rootCanonical).path.replace('\\', '/')
        return AppResult.Success(rel)
    }

    private fun isInsideRoot(root: java.nio.file.Path, target: java.nio.file.Path): Boolean {
        val normRoot = root.normalize()
        val normTarget = target.normalize()
        return normTarget == normRoot || normTarget.startsWith(normRoot)
    }
}
