package io.codeforge.android.feature.palette

/**
 * Ranks items by subsequence fuzzy score with consecutive, word-boundary, and prefix bonuses.
 */
object FuzzyMatcher {
    data class MatchResult<T>(
        val item: T,
        val score: Int,
        val matchedIndices: List<Int>,
    )

    fun score(query: String, candidate: String): Pair<Int, List<Int>>? {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return 0 to emptyList()
        val c = candidate.lowercase()

        var qi = 0
        var score = 0
        var consecutive = 0
        val indices = ArrayList<Int>(q.length)

        for (ci in c.indices) {
            if (qi >= q.length) break
            if (c[ci] == q[qi]) {
                indices.add(ci)
                consecutive++
                score += 10 + consecutive * 6
                if (ci == 0 || c[ci - 1] in charArrayOf('/', '_', '-', ' ', '.')) {
                    score += 12
                }
                qi++
            } else {
                consecutive = 0
            }
        }
        if (qi < q.length) return null
        // Prefer shorter candidates on tie
        score -= (c.length - q.length).coerceAtMost(40)
        return score to indices
    }

    fun <T> rank(
        query: String,
        items: List<T>,
        labelSelector: (T) -> String,
    ): List<MatchResult<T>> {
        if (query.isBlank()) {
            return items.map { MatchResult(it, 0, emptyList()) }
        }
        return items.mapNotNull { item ->
            val (s, idx) = score(query, labelSelector(item)) ?: return@mapNotNull null
            MatchResult(item, s, idx)
        }.sortedByDescending { it.score }
    }
}
