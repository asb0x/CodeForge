package io.codeforge.android.core.storage

import kotlinx.serialization.Serializable

enum class CodeLanguage(
    val id: String,
    val displayName: String,
    val extensions: Set<String>,
    val textMateScope: String,
) {
    PYTHON("python", "Python", setOf("py", "pyw"), "source.python"),
    C("c", "C", setOf("c", "h"), "source.c"),
    CPP("cpp", "C++", setOf("cpp", "cc", "cxx", "hpp"), "source.cpp"),
    JAVASCRIPT("javascript", "JavaScript", setOf("js", "mjs", "cjs"), "source.js"),
    LUA("lua", "Lua", setOf("lua"), "source.lua"),
    HTML("html", "HTML", setOf("html", "htm"), "text.html.basic"),
    CSS("css", "CSS", setOf("css"), "source.css"),
    SHELL("shell", "Shell", setOf("sh", "bash"), "source.shell"),
    JSON("json", "JSON", setOf("json"), "source.json"),
    MARKDOWN("markdown", "Markdown", setOf("md", "markdown"), "text.html.markdown"),
    PLAIN_TEXT("text", "Plain Text", emptySet(), "text.plain");

    companion object {
        fun detect(fileName: String, firstLine: String? = null): CodeLanguage {
            val ext = fileName.substringAfterLast('.', "").lowercase()
            entries.firstOrNull { ext in it.extensions }?.let { return it }
            val line = firstLine?.trim().orEmpty()
            if (line.startsWith("#!")) {
                return when {
                    "python" in line -> PYTHON
                    "node" in line || "qjs" in line -> JAVASCRIPT
                    "lua" in line -> LUA
                    "sh" in line || "bash" in line -> SHELL
                    else -> PLAIN_TEXT
                }
            }
            return PLAIN_TEXT
        }
    }
}

data class ProjectNode(
    val uriString: String,
    val name: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val parentUriString: String?,
)

data class ProjectRoot(
    val rootUriString: String,
    val name: String,
    val isSafTree: Boolean,
    val localPath: String?,
)

data class SearchMatch(
    val file: ProjectNode,
    val lineNumber: Int,
    val column: Int,
    val linePreview: String,
)

@Serializable
data class FileDraftSnapshot(
    val uriString: String,
    val content: String,
    val cursorLine: Int,
    val cursorColumn: Int,
    val isDirty: Boolean,
    val undoStack: List<String> = emptyList(),
    val redoStack: List<String> = emptyList(),
)
