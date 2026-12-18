package io.codeforge.android.core.aiactions.debug

data class TraceFrame(
    val filePath: String,
    val line: Int,
    val column: Int = 1,
    val message: String,
)

data class ParsedDiagnosticTrace(
    val errorSummary: String,
    val frames: List<TraceFrame>,
    val primaryFrame: TraceFrame?,
    val rawExcerpt: String,
)

/**
 * Parses compiler errors and runtime stack traces from Python, C/TinyCC, Java/Kotlin,
 * JavaScript/QuickJS, and Lua output into structured [TraceFrame] locations.
 */
object TraceAndErrorParser {
    private val pythonFrame = Regex("""File "([^"]+)", line (\d+)(?:, in (.+))?""")
    private val jvmFrame = Regex("""at\s+[\w.$]+\(([^():]+\.[A-Za-z0-9]+):(\d+)\)""")
    private val compilerColon = Regex("""([^\s:()]+\.[A-Za-z0-9]{1,8}):(\d+)(?::(\d+))?:\s*(?:(error|warning|fatal error):\s*)?(.*)""", RegexOption.IGNORE_CASE)
    private val luaColon = Regex("""(?:luac?: )?([^\s:]+\.lua):(\d+):\s*(.*)""")

    fun parse(rawOutput: String, maxLines: Int = 150): ParsedDiagnosticTrace {
        val lines = rawOutput.lines().takeLast(maxLines)
        val frames = mutableListOf<TraceFrame>()
        val errorLines = mutableListOf<String>()

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue

            pythonFrame.find(trimmed)?.let { m ->
                frames += TraceFrame(
                    filePath = m.groupValues[1],
                    line = m.groupValues[2].toIntOrNull() ?: 1,
                    message = trimmed,
                )
                return@let
            } ?: jvmFrame.find(trimmed)?.let { m ->
                frames += TraceFrame(
                    filePath = m.groupValues[1],
                    line = m.groupValues[2].toIntOrNull() ?: 1,
                    message = trimmed,
                )
                return@let
            } ?: luaColon.find(trimmed)?.let { m ->
                frames += TraceFrame(
                    filePath = m.groupValues[1],
                    line = m.groupValues[2].toIntOrNull() ?: 1,
                    message = m.groupValues[3].ifBlank { trimmed },
                )
                return@let
            } ?: compilerColon.find(trimmed)?.let { m ->
                val path = m.groupValues[1]
                if (!path.startsWith("http", ignoreCase = true)) {
                    frames += TraceFrame(
                        filePath = path,
                        line = m.groupValues[2].toIntOrNull() ?: 1,
                        column = m.groupValues[3].toIntOrNull() ?: 1,
                        message = m.groupValues[5].ifBlank { trimmed },
                    )
                }
            }

            if (isErrorIndicator(trimmed)) {
                errorLines += trimmed
            }
        }

        val summary = errorLines.lastOrNull()
            ?: frames.lastOrNull()?.message
            ?: lines.lastOrNull { it.isNotBlank() }
            ?: "Runtime/build error"

        return ParsedDiagnosticTrace(
            errorSummary = summary.take(240),
            frames = frames.distinctBy { "${it.filePath}:${it.line}" },
            primaryFrame = frames.firstOrNull(),
            rawExcerpt = lines.joinToString("\n"),
        )
    }

    private fun isErrorIndicator(line: String): Boolean {
        val l = line.lowercase()
        return "error" in l || "exception" in l || "traceback" in l || "failed" in l || "syntaxerror" in l
    }
}
