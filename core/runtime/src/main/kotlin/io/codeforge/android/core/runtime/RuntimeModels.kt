package io.codeforge.android.core.runtime

import io.codeforge.android.core.storage.CodeLanguage
import io.codeforge.android.core.storage.ProjectRoot
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.Flow
import java.io.File

enum class RuntimeKind(
    val moduleName: String,
    val binaryName: String,
    val displayName: String,
) {
    PYTHON("runtime_python", "libpython_exec.so", "MicroPython"),
    JAVASCRIPT("runtime_js", "libquickjs_exec.so", "QuickJS"),
    C("runtime_c", "libtcc_exec.so", "TinyCC"),
    LUA("runtime_lua", "liblua_exec.so", "Lua 5.4");

    companion object {
        fun forLanguage(language: CodeLanguage): RuntimeKind? = when (language) {
            CodeLanguage.PYTHON -> PYTHON
            CodeLanguage.JAVASCRIPT -> JAVASCRIPT
            CodeLanguage.C -> C
            CodeLanguage.LUA -> LUA
            else -> null
        }
    }
}

data class RunRequest(
    val fileUriString: String,
    val fileName: String,
    val relativePath: String,
    val language: CodeLanguage,
    val projectRoot: ProjectRoot?,
    val timeoutSeconds: Int = 30,
    val preferTermux: Boolean = false,
    val stdinChannel: ReceiveChannel<String>? = null,
)

sealed interface RunEvent {
    data class Info(val message: String) : RunEvent
    data class Stdout(val bytes: ByteArray) : RunEvent
    data class Stderr(val bytes: ByteArray) : RunEvent
    data class Exit(val code: Int, val durationMs: Long, val stagedDir: File? = null) : RunEvent
    data class Failure(val message: String, val cause: Throwable? = null) : RunEvent
}

data class StagedFileChange(
    val relativePath: String,
    val stagedFile: File,
    val isNew: Boolean,
)

data class ParsedProblemLocation(
    val filePath: String,
    val line: Int,
    val column: Int,
    val message: String,
    val isError: Boolean,
)

interface CodeRunner {
    val id: String
    fun supports(language: CodeLanguage): Boolean
    fun isAvailable(): Boolean
    fun run(request: RunRequest): Flow<RunEvent>
}
