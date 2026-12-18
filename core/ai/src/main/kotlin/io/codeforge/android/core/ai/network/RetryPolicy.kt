package io.codeforge.android.core.ai.network

import io.codeforge.android.core.ai.model.AiError
import kotlinx.coroutines.delay
import kotlin.math.min
import kotlin.random.Random

/**
 * Bounded exponential backoff policy for transient AI API failures (HTTP 429 and 5xx only).
 */
data class RetryPolicy(
    val maxAttempts: Int = 3,
    val baseDelayMs: Long = 500L,
    val maxDelayMs: Long = 8_000L,
    val jitterRatio: Double = 0.2,
) {
    fun shouldRetry(error: AiError, attemptIndex: Int, hasEmittedContent: Boolean): Boolean {
        if (hasEmittedContent) return false
        if (attemptIndex + 1 >= maxAttempts) return false
        return when (error) {
            is AiError.RateLimited -> true
            is AiError.ServerError -> error.statusCode in 500..599
            is AiError.Timeout, is AiError.Network -> true
            else -> false
        }
    }

    fun computeDelayMs(error: AiError, attemptIndex: Int): Long {
        if (error is AiError.RateLimited && error.retryAfterMs != null && error.retryAfterMs > 0L) {
            return min(error.retryAfterMs, maxDelayMs * 2)
        }
        val exp = baseDelayMs * (1L shl attemptIndex.coerceIn(0, 6))
        val capped = min(exp, maxDelayMs)
        val jitter = (capped * jitterRatio * Random.nextDouble()).toLong()
        return capped + jitter
    }

    suspend fun waitBeforeRetry(error: AiError, attemptIndex: Int) {
        delay(computeDelayMs(error, attemptIndex))
    }

    companion object {
        fun parseRetryAfterMs(headerValue: String?): Long? {
            val trimmed = headerValue?.trim() ?: return null
            val seconds = trimmed.toLongOrNull() ?: return null
            return (seconds * 1000L).coerceAtLeast(0L)
        }
    }
}
