package io.codeforge.android.core.aiactions.diff

import java.security.MessageDigest
import java.util.UUID

/**
 * Generates contextual unified diffs, parses unified diff hunks, and reconstructs patched text
 * using only user-accepted hunks.
 */
object UnifiedDiffEngine {
    private const val CONTEXT_LINES = 3

    fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun createProposal(
        fileUriString: String,
        relativePath: String,
        originalContent: String,
        proposedContent: String,
        summary: String = "",
        proposalId: String = UUID.randomUUID().toString(),
    ): FilePatchProposal {
        val hunks = computeHunks(originalContent, proposedContent)
        val rendered = renderUnifiedDiff(relativePath, hunks)
        return FilePatchProposal(
            id = proposalId,
            fileUriString = fileUriString,
            relativePath = relativePath,
            baseSha256 = sha256(originalContent),
            originalContent = originalContent,
            proposedContent = proposedContent,
            hunks = hunks,
            unifiedDiffText = rendered,
            status = PatchProposalStatus.PENDING,
            summary = summary,
        )
    }

    fun computeHunks(originalContent: String, proposedContent: String): List<DiffHunk> {
        val oldLines = splitLinesPreservingStructure(originalContent)
        val newLines = splitLinesPreservingStructure(proposedContent)
        if (oldLines == newLines) return emptyList()

        val ops = computeLineOps(oldLines, newLines)
        // Identify changed operation indices and expand with CONTEXT_LINES
        val changeIndices = ops.indices.filter { ops[it].type != DiffLineType.CONTEXT }
        if (changeIndices.isEmpty()) return emptyList()

        val ranges = mutableListOf<IntRange>()
        for (idx in changeIndices) {
            val start = (idx - CONTEXT_LINES).coerceAtLeast(0)
            val end = (idx + CONTEXT_LINES).coerceAtMost(ops.lastIndex)
            if (ranges.isNotEmpty() && start <= ranges.last().last + 1) {
                val prev = ranges.removeAt(ranges.lastIndex)
                ranges += (prev.first..end)
            } else {
                ranges += (start..end)
            }
        }

        return ranges.mapIndexed { hunkIndex, range ->
            val slice = ops.subList(range.first, range.last + 1)
            val oldStart = slice.firstNotNullOfOrNull { it.oldLineNumber }
                ?: (slice.firstOrNull()?.newLineNumber ?: 1)
            val newStart = slice.firstNotNullOfOrNull { it.newLineNumber }
                ?: (slice.firstOrNull()?.oldLineNumber ?: 1)
            val oldCount = slice.count { it.type == DiffLineType.CONTEXT || it.type == DiffLineType.REMOVE }
            val newCount = slice.count { it.type == DiffLineType.CONTEXT || it.type == DiffLineType.ADD }
            val header = "@@ -$oldStart,$oldCount +$newStart,$newCount @@"
            DiffHunk(
                id = "hunk_${hunkIndex + 1}",
                header = header,
                oldStart = oldStart,
                oldCount = oldCount,
                newStart = newStart,
                newCount = newCount,
                lines = slice,
                accepted = true,
            )
        }
    }

    fun applyAcceptedHunks(originalContent: String, hunks: List<DiffHunk>): String {
        val acceptedHunks = hunks.filter { it.accepted }.sortedBy { it.oldStart }
        if (acceptedHunks.isEmpty()) return originalContent

        val oldLines = splitLinesPreservingStructure(originalContent)
        val out = mutableListOf<String>()
        var oldCursor = 1 // 1-based line number

        for (hunk in acceptedHunks) {
            // Emit unchanged lines before this hunk
            while (oldCursor < hunk.oldStart && oldCursor - 1 < oldLines.size) {
                out += oldLines[oldCursor - 1]
                oldCursor++
            }
            for (line in hunk.lines) {
                when (line.type) {
                    DiffLineType.CONTEXT -> {
                        if (oldCursor - 1 < oldLines.size) {
                            out += oldLines[oldCursor - 1]
                        } else {
                            out += line.content
                        }
                        oldCursor++
                    }
                    DiffLineType.REMOVE -> {
                        oldCursor++
                    }
                    DiffLineType.ADD -> {
                        out += line.content
                    }
                }
            }
        }

        while (oldCursor - 1 < oldLines.size) {
            out += oldLines[oldCursor - 1]
            oldCursor++
        }

        val hadTrailingNewline = originalContent.endsWith('\n')
        val joined = out.joinToString("\n")
        return if (hadTrailingNewline && joined.isNotEmpty()) "$joined\n" else joined
    }

    fun renderUnifiedDiff(relativePath: String, hunks: List<DiffHunk>): String {
        if (hunks.isEmpty()) return ""
        return buildString {
            append("--- a/").append(relativePath).append('\n')
            append("+++ b/").append(relativePath).append('\n')
            for (hunk in hunks) {
                append(hunk.header).append('\n')
                for (line in hunk.lines) {
                    val prefix = when (line.type) {
                        DiffLineType.CONTEXT -> " "
                        DiffLineType.ADD -> "+"
                        DiffLineType.REMOVE -> "-"
                    }
                    append(prefix).append(line.content).append('\n')
                }
            }
        }
    }

    fun extractCodeBlock(modelResponse: String): String {
        val trimmed = modelResponse.trim()
        val fenceStart = trimmed.indexOf("```")
        if (fenceStart < 0) return trimmed
        val afterOpen = trimmed.indexOf('\n', fenceStart)
        if (afterOpen < 0) return trimmed
        val fenceEnd = trimmed.indexOf("```", afterOpen + 1)
        return if (fenceEnd > afterOpen) {
            trimmed.substring(afterOpen + 1, fenceEnd).trimEnd('\r', '\n')
        } else {
            trimmed
        }
    }

    private fun splitLinesPreservingStructure(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val normalized = text.replace("\r\n", "\n")
        val withoutFinal = if (normalized.endsWith('\n')) normalized.dropLast(1) else normalized
        return withoutFinal.split('\n')
    }

    private fun computeLineOps(oldLines: List<String>, newLines: List<String>): List<DiffLine> {
        val m = oldLines.size
        val n = newLines.size
        // Guard memory for huge files (>4000 lines): fall back to single-hunk replace
        if (m.toLong() * n.toLong() > 4_000_000L) {
            val out = mutableListOf<DiffLine>()
            oldLines.forEachIndexed { idx, s -> out += DiffLine(DiffLineType.REMOVE, s, idx + 1, null) }
            newLines.forEachIndexed { idx, s -> out += DiffLine(DiffLineType.ADD, s, null, idx + 1) }
            return out
        }

        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in m - 1 downTo 0) {
            for (j in n - 1 downTo 0) {
                dp[i][j] = if (oldLines[i] == newLines[j]) {
                    1 + dp[i + 1][j + 1]
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }

        val result = mutableListOf<DiffLine>()
        var i = 0
        var j = 0
        while (i < m && j < n) {
            when {
                oldLines[i] == newLines[j] -> {
                    result += DiffLine(DiffLineType.CONTEXT, oldLines[i], i + 1, j + 1)
                    i++
                    j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    result += DiffLine(DiffLineType.REMOVE, oldLines[i], i + 1, null)
                    i++
                }
                else -> {
                    result += DiffLine(DiffLineType.ADD, newLines[j], null, j + 1)
                    j++
                }
            }
        }
        while (i < m) {
            result += DiffLine(DiffLineType.REMOVE, oldLines[i], i + 1, null)
            i++
        }
        while (j < n) {
            result += DiffLine(DiffLineType.ADD, newLines[j], null, j + 1)
            j++
        }
        return result
    }
}
