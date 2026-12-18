package io.codeforge.android.core.context.retrieval

import io.codeforge.android.core.ai.model.AiProviderConfig
import io.codeforge.android.core.common.CodeForgeDispatchers
import io.codeforge.android.core.context.budget.TokenBudgeter
import io.codeforge.android.core.context.model.ChunkKind
import io.codeforge.android.core.context.model.CodeChunk
import io.codeforge.android.core.context.model.ContextQueryIntent
import io.codeforge.android.core.context.model.PackedContext
import io.codeforge.android.core.context.model.RetrievedChunk
import io.codeforge.android.core.context.store.ContextIndexStore
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Retrieves relevant workspace context using FTS + symbol/usage lookup first, with optional
 * embedding reranking when configured and reachable.
 */
@Singleton
class ContextRetriever @Inject constructor(
    private val store: ContextIndexStore,
    private val embeddingClient: AiEmbeddingClient,
    private val dispatchers: CodeForgeDispatchers,
) {
    private val stopTerms = setOf(
        "where", "implemented", "which", "files", "change", "feature", "find", "usages",
        "overview", "architecture", "explain", "about", "what", "does", "this", "that",
        "with", "from", "into", "the", "and", "for", "how",
    )

    suspend fun retrieveAndPack(
        projectKey: String,
        query: String,
        maxContextTokens: Int,
        outputReserveTokens: Int = 2048,
        activeFilePath: String? = null,
        redactSecrets: Boolean = true,
        embeddingProvider: AiProviderConfig? = null,
    ): PackedContext = withContext(dispatchers.default) {
        val intent = classifyIntent(query)
        val tokens = extractQueryTokens(query)
        val candidates = linkedMapOf<String, RetrievedChunk>()

        fun addCandidate(chunk: CodeChunk, score: Double, reason: String) {
            val key = "${chunk.filePath}:${chunk.startLine}-${chunk.endLine}"
            val existing = candidates[key]
            if (existing == null || score > existing.score) {
                candidates[key] = RetrievedChunk(chunk, score, reason)
            }
        }

        when (intent) {
            ContextQueryIntent.ARCHITECTURE_OVERVIEW -> {
                store.getOverviewChunks(projectKey, limit = 50).forEachIndexed { idx, chunk ->
                    val kindWeight = when (chunk.kind) {
                        ChunkKind.CLASS -> 3.0
                        ChunkKind.IMPORT -> 2.2
                        ChunkKind.SECTION -> 2.0
                        ChunkKind.FUNCTION -> 1.6
                        ChunkKind.BLOCK -> 1.0
                    }
                    addCandidate(chunk, kindWeight - idx * 0.01, "architecture symbol")
                }
            }
            ContextQueryIntent.FIND_DEFINITION -> {
                val target = extractPrimarySymbol(query) ?: tokens.firstOrNull().orEmpty()
                if (target.isNotEmpty()) {
                    store.findBySymbol(projectKey, target, limit = 25).forEach { chunk ->
                        val exact = chunk.symbolName.equals(target, ignoreCase = true)
                        addCandidate(chunk, if (exact) 10.0 else 6.5, "symbol definition '$target'")
                    }
                }
                if (tokens.isNotEmpty()) {
                    store.searchFts(projectKey, tokens, limit = 25).forEach { chunk ->
                        addCandidate(chunk, 3.0, "keyword match")
                    }
                }
            }
            ContextQueryIntent.FIND_USAGES -> {
                val target = extractPrimarySymbol(query) ?: tokens.firstOrNull().orEmpty()
                if (target.isNotEmpty()) {
                    store.findUsages(projectKey, target, limit = 40).forEach { chunk ->
                        val inRefs = chunk.references.any { it.equals(target, ignoreCase = true) }
                        addCandidate(chunk, if (inRefs) 8.0 else 5.0, "usage of '$target'")
                    }
                }
            }
            ContextQueryIntent.FILES_TO_CHANGE, ContextQueryIntent.GENERAL_QA -> {
                if (tokens.isNotEmpty()) {
                    store.searchFts(projectKey, tokens, limit = 40).forEachIndexed { idx, chunk ->
                        val symbolHit = tokens.any { tok ->
                            chunk.symbolName?.contains(tok, ignoreCase = true) == true
                        }
                        val pathHit = tokens.any { tok ->
                            chunk.filePath.contains(tok, ignoreCase = true)
                        }
                        val base = (40 - idx) * 0.15 + (if (symbolHit) 4.0 else 0.0) + (if (pathHit) 3.0 else 0.0)
                        addCandidate(chunk, base + 2.0, if (intent == ContextQueryIntent.FILES_TO_CHANGE) "impact candidate" else "FTS match")
                    }
                }
            }
        }

        // Fallback if query yielded no direct FTS hits (e.g. broad question)
        if (candidates.isEmpty()) {
            store.getOverviewChunks(projectKey, limit = 20).forEach { chunk ->
                addCandidate(chunk, 1.5, "project overview fallback")
            }
        }

        var usedEmbeddings = false
        val rankedList = if (embeddingProvider != null && embeddingProvider.supportsEmbeddings && candidates.isNotEmpty()) {
            val queryVec = embeddingClient.embedText(embeddingProvider, query)
            if (queryVec != null) {
                usedEmbeddings = true
                candidates.values.map { item ->
                    val chunkVec = item.chunk.embedding
                    if (chunkVec != null) {
                        val sim = HttpAiEmbeddingClient.cosineSimilarity(queryVec, chunkVec)
                        item.copy(score = item.score + sim * 5.0, matchReason = "${item.matchReason} + embedding")
                    } else {
                        item
                    }
                }
            } else {
                candidates.values.toList()
            }
        } else {
            candidates.values.toList()
        }

        TokenBudgeter.pack(
            rankedChunks = rankedList,
            modelMaxContextTokens = maxContextTokens,
            outputReserveTokens = outputReserveTokens,
            activeFilePath = activeFilePath,
            redactSecrets = redactSecrets,
            usedEmbeddings = usedEmbeddings,
        )
    }

    fun classifyIntent(query: String): ContextQueryIntent {
        val q = query.lowercase()
        return when {
            "architecture" in q || "overview" in q || "project structure" in q || "how is this organized" in q ->
                ContextQueryIntent.ARCHITECTURE_OVERVIEW
            "where is" in q && ("implemented" in q || "defined" in q || "located" in q) ->
                ContextQueryIntent.FIND_DEFINITION
            "find usages" in q || "where is" in q && "used" in q || "references to" in q || "who calls" in q ->
                ContextQueryIntent.FIND_USAGES
            "which files" in q && ("change" in q || "edit" in q || "modify" in q || "update" in q) ->
                ContextQueryIntent.FILES_TO_CHANGE
            else -> ContextQueryIntent.GENERAL_QA
        }
    }

    private fun extractPrimarySymbol(query: String): String? {
        val quoted = Regex("""[`'"]([A-Za-z_][A-Za-z0-9_.]*)[`'"]""").find(query)?.groupValues?.getOrNull(1)
        if (!quoted.isNullOrBlank()) return quoted.substringAfterLast('.')
        // Prefer CamelCase or snake_case identifier
        val candidates = Regex("""\b([A-Za-z_][A-Za-z0-9_]{2,})\b""").findAll(query)
            .map { it.groupValues[1] }
            .filterNot { it.lowercase() in stopTerms }
            .toList()
        return candidates.firstOrNull { ch -> ch.any { it.isUpperCase() } || '_' in ch }
            ?: candidates.lastOrNull()
    }

    private fun extractQueryTokens(query: String): List<String> =
        Regex("""\b([A-Za-z_][A-Za-z0-9_]{1,})\b""")
            .findAll(query)
            .map { it.groupValues[1] }
            .filterNot { it.lowercase() in stopTerms }
            .distinct()
            .take(10)
            .toList()
}
