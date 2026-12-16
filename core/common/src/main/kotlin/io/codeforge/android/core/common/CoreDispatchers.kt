package io.codeforge.android.core.common

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Provides injectable coroutine dispatchers so production and test code share the same contract.
 */
interface CodeForgeDispatchers {
    val io: CoroutineDispatcher
    val default: CoroutineDispatcher
    val main: CoroutineDispatcher
}

@Singleton
class DefaultCodeForgeDispatchers @Inject constructor() : CodeForgeDispatchers {
    override val io: CoroutineDispatcher = Dispatchers.IO
    override val default: CoroutineDispatcher = Dispatchers.Default
    override val main: CoroutineDispatcher = Dispatchers.Main.immediate
}

/**
 * Structured outcome wrapper for repository and runtime operations.
 */
sealed interface AppResult<out T> {
    data class Success<T>(val value: T) : AppResult<T>
    data class Error(
        val message: String,
        val cause: Throwable? = null,
    ) : AppResult<Nothing>
}
