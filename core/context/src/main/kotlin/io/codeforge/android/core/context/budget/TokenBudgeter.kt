package io.codeforge.android.core.context.budget

import io.codeforge.android.core.ai.security.PromptGuard
import io.codeforge.android.core.ai.security.SecretScanner
import io.codeforge.android.core.context.model.IncludedContextFile
import io.codeforge.android.core.context.model.PackedContext
import io.codeforge.android.core.context.model.RetrievedChunk
import kotlin.math.ceil

/**
 * Estimates tokens, deduplicates overlapping chunks, packs ranked context within
 * `maxContextTokens - outputReserveTokens`, runs secret scanning, wraps chunks as untrusted data,
 * and records exact file attribution for UI display.
 */
object TokenBudgeter {
    private const val CHARS_PER_TOKEN = 3.8

    fun estimateTokens(text: String): Int {
        if (text.isEmpty()) return 0
        return ceil(text.length / CHARS_PER_TOKEN).toInt().coerceAtLeast(1)
    }

    fun pack(
        rankedChunks: List<RetrievedChunk>,
        modelMaxContextTokens: Int,
        outputReserveTokens: Int = 2048,
        activeFilePath: String? = null,
        redactSecrets: Boolean = true,
        usedEmbeddings: Boolean = false,
    ): PackedContext {
        val availableBudget = (modelMaxContextTokens - outputReserveTokens).coerceAtLeast(512)
        // Boost active file chunks gently without drowning top hits
        val sorted = rankedChunks
            .map { item ->
                val boost = if (activeFilePath != null && item.chunk.filePath == activeFilePath) 1.25 else 1.0
                item.copy(score = item.score * boost)
            }
            .sortedByDescending { it.score }

        val selected = mutableListOf<RetrievedChunk>()
        val seenRanges = mutableMapOf<String, MutableList<IntRange>>()
        var usedTokens = 0
        var totalRedacted = 0
        val renderedBlocks = mutableListOf<String>()

        for (candidate in sorted) {
            val chunk = candidate.chunk
            val range = chunk.startLine..chunk.endLine
            val existingRanges = seenRanges.getOrPut(chunk.filePath) { mutableListOf() }
            if (existingRanges.any { overlapsMostly(it, range) }) continue

            val rawContent = if (redactSecrets) {
                val scan = SecretScanner.scanAndRedact(chunk.content)
                totalRedacted += scan.findingsCount
                scan.redactedText
            } else {
                chunk.content
            }

            val label = buildString {
                append(chunk.filePath).append(":").append(chunk.startLine).append("-").append(chunk.endLine)
                if (!chunk.symbolName.isNullOrBlank()) {
                    append(" (").append(chunk.symbolName).append(")")
                }
            }
            val wrapped = PromptGuard.wrapUntrusted("code_chunk", label, rawContent)
            val tokens = estimateTokens(wrapped) + 6

            if (usedTokens + tokens > availableBudget) {
                if (selected.isEmpty()) {
                    // Truncate single top chunk to fit budget rather than returning empty
                    val maxChars = ((availableBudget - 40).coerceAtLeast(200) * CHARS_PER_TOKEN).toInt()
                    val clipped = PromptGuard.wrapUntrusted("code_chunk", label, rawContent.take(maxChars) + "\n... [truncated]")
                    selected += candidate
                    existingRanges += range
                    renderedBlocks += clipped
                    usedTokens += estimateTokens(clipped)
                }
                continue
            }

            selected += candidate
            existingRanges += range
            renderedBlocks += wrapped
            usedTokens += tokens
        }

        val includedFiles = selected
            .groupBy { it.chunk.filePath }
            .map { (path, group) ->
                IncludedContextFile(
                    filePath = path,
                    fileUriString = group.first().chunk.fileUriString,
                    lineRanges = group.map { it.chunk.startLine..it.chunk.endLine }.sortedBy { it.first },
                    estimatedTokens = group.sumOf { estimateTokens(it.chunk.content) },
                    matchReason = group.first().matchReason,
                )
            }

        return PackedContext(
            formattedPromptContext = renderedBlocks.joinToString("\n\n"),
            chunks = selected,
            includedFiles = includedFiles,
            estimatedTokens = usedTokens,
            budgetTokens = availableBudget,
            redactedSecretsCount = totalRedacted,
            usedEmbeddings = usedEmbeddings,
        )
    }

    private fun overlapsMostly(a: IntRange, b: IntRange): Boolean {
        val start = maxOf(a.first, b.first)
        val end = minOf(a.last, b.last)
        if (end < start) return false
        val overlap = end - start + 1
        val minLen = minOf(a.last - a.first + 1, b.last - b.first + 1).coerceAtLeast(1)
        return overlap.toDouble() / minLen >= 0.7
    }
}
