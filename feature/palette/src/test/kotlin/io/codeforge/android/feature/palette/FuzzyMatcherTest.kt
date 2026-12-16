package io.codeforge.android.feature.palette

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FuzzyMatcherTest {
    @Test
    fun `fuzzy matcher ranks exact prefix and word-boundary matches highest`() {
        val ranked = FuzzyMatcher.rank(
            query = "rf",
            items = listOf("buffer_size", "run_file", "preferences"),
        ) { it }
        assertEquals("run_file", ranked.first().item)
        assertTrue(ranked.first().score > ranked.last().score)
    }

    @Test
    fun `fuzzy matcher returns null when characters are missing`() {
        assertNull(FuzzyMatcher.score("xyz", "main.py"))
    }
}
