package io.codeforge.android.core.context.chunker

import io.codeforge.android.core.context.model.ChunkKind
import io.codeforge.android.core.context.model.CodeChunk
import io.codeforge.android.core.storage.CodeLanguage

/**
 * Splits source files into syntax-boundary chunks (imports, classes, functions, sections, blocks)
 * and extracts symbol names, imports, and identifier references for Kotlin, Java, Python, JS/TS,
 * C/C++, Lua, Markdown, and generic text.
 */
object CodeChunker {
    private const val MAX_CHUNK_LINES = 80
    private const val OVERLAP_LINES = 8

    private val kotlinImport = Regex("""^\s*import\s+([a-zA-Z0-9_.*]+)""")
    private val kotlinClass = Regex("""^\s*(?:(?:public|private|internal|protected|open|abstract|sealed|data|value|enum|annotation)\s+)*(?:class|interface|object|enum\s+class)\s+([A-Za-z_][A-Za-z0-9_]*)""")
    private val kotlinFun = Regex("""^\s*(?:(?:public|private|internal|protected|override|suspend|inline|operator|infix|tailrec|open|abstract)\s+)*fun\s+(?:<[^>]+>\s*)?(?:[A-Za-z0-9_<>?,.\s]+\.)?([A-Za-z_][A-Za-z0-9_]*)\s*\(""")

    private val javaClass = Regex("""^\s*(?:(?:public|private|protected|abstract|final|static)\s+)*(?:class|interface|enum|record)\s+([A-Za-z_][A-Za-z0-9_]*)""")
    private val javaMethod = Regex("""^\s*(?:(?:public|private|protected|static|final|synchronized|abstract|native)\s+)+(?:[A-Za-z0-9_<>\[\],.\s]+)\s+([A-Za-z_][A-Za-z0-9_]*)\s*\([^;]*\)\s*(?:throws\s+[^{]+)?\{?""")

    private val pyImport = Regex("""^\s*(?:from\s+([a-zA-Z0-9_.]+)\s+import|import\s+([a-zA-Z0-9_.,\s]+))""")
    private val pyClass = Regex("""^\s*class\s+([A-Za-z_][A-Za-z0-9_]*)""")
    private val pyDef = Regex("""^\s*(?:async\s+)?def\s+([A-Za-z_][A-Za-z0-9_]*)\s*\(""")

    private val jsImport = Regex("""^\s*import\s+.*?from\s+['"]([^'"]+)['"]|^\s*(?:const|let|var)\s+.*?require\(\s*['"]([^'"]+)['"]\s*\)""")
    private val jsClass = Regex("""^\s*(?:export\s+(?:default\s+)?)?(?:abstract\s+)?class\s+([A-Za-z_$][A-Za-z0-9_$]*)""")
    private val jsFun = Regex("""^\s*(?:export\s+(?:default\s+)?)?(?:async\s+)?function\s+([A-Za-z_$][A-Za-z0-9_$]*)\s*\(|^\s*(?:export\s+)?(?:const|let|var)\s+([A-Za-z_$][A-Za-z0-9_$]*)\s*=\s*(?:async\s*)?\([^)]*\)\s*=>""")

    private val cInclude = Regex("""^\s*#include\s+[<"]([^>"]+)[>"]""")
    private val cFunc = Regex("""^\s*(?:static\s+|inline\s+|extern\s+)*(?:[A-Za-z_][A-Za-z0-9_*\s]+)\s+([A-Za-z_][A-Za-z0-9_]*)\s*\([^;]*\)\s*\{?\s*$""")

    private val luaFun = Regex("""^\s*(?:local\s+)?function\s+([A-Za-z_][A-Za-z0-9_.:]*)""")
    private val mdHeading = Regex("""^\s*(#{1,3})\s+(.+)$""")
    private val identifierRegex = Regex("""\b([A-Za-z_][A-Za-z0-9_]{2,})\b""")

    private val stopWords = setOf(
        "val", "var", "fun", "class", "object", "interface", "return", "true", "false", "null",
        "void", "int", "str", "string", "boolean", "const", "let", "function", "import", "from",
        "def", "self", "this", "super", "else", "elif", "for", "while", "when", "switch", "case",
        "break", "continue", "public", "private", "internal", "protected", "override", "suspend",
        "async", "await", "try", "catch", "finally", "throw", "new", "package", "local", "end",
    )

    fun chunkFile(
        projectKey: String,
        filePath: String,
        fileUriString: String,
        content: String,
        language: CodeLanguage = detectLanguageForChunking(filePath),
    ): List<CodeChunk> {
        val lines = content.lines()
        if (lines.isEmpty() || content.isBlank()) return emptyList()

        val imports = extractImports(lines, filePath, language)
        val declarations = findBoundaries(lines, filePath, language)

        if (declarations.isEmpty()) {
            return sliceFixedWindows(
                projectKey = projectKey,
                filePath = filePath,
                fileUriString = fileUriString,
                languageId = language.id,
                lines = lines,
                imports = imports,
                startIndex = 0,
                endIndex = lines.size - 1,
                kind = ChunkKind.BLOCK,
                symbolName = null,
            )
        }

        val chunks = mutableListOf<CodeChunk>()

        // Capture top preamble / imports if before first declaration
        val firstDeclLine = declarations.first().lineIndex
        if (firstDeclLine > 0) {
            val preambleText = lines.subList(0, firstDeclLine).joinToString("\n").trim()
            if (preambleText.isNotEmpty()) {
                chunks += CodeChunk(
                    projectKey = projectKey,
                    filePath = filePath,
                    fileUriString = fileUriString,
                    languageId = language.id,
                    kind = if (imports.isNotEmpty()) ChunkKind.IMPORT else ChunkKind.BLOCK,
                    symbolName = null,
                    imports = imports,
                    references = extractReferences(preambleText, null),
                    startLine = 1,
                    endLine = firstDeclLine,
                    content = lines.subList(0, firstDeclLine).joinToString("\n"),
                )
            }
        }

        for (i in declarations.indices) {
            val decl = declarations[i]
            val startIdx = decl.lineIndex
            val nextStart = if (i + 1 < declarations.size) declarations[i + 1].lineIndex - 1 else lines.size - 1
            val endIdx = nextStart.coerceAtLeast(startIdx)
            chunks += sliceFixedWindows(
                projectKey = projectKey,
                filePath = filePath,
                fileUriString = fileUriString,
                languageId = language.id,
                lines = lines,
                imports = imports,
                startIndex = startIdx,
                endIndex = endIdx,
                kind = decl.kind,
                symbolName = decl.symbolName,
            )
        }

        return chunks
    }

    private fun detectLanguageForChunking(filePath: String): CodeLanguage {
        val ext = filePath.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "kt", "kts" -> CodeLanguage.PLAIN_TEXT // handled specially via filePath extension below
            "java" -> CodeLanguage.PLAIN_TEXT
            else -> CodeLanguage.detect(filePath)
        }
    }

    private data class Boundary(val lineIndex: Int, val kind: ChunkKind, val symbolName: String)

    private fun findBoundaries(lines: List<String>, filePath: String, language: CodeLanguage): List<Boundary> {
        val ext = filePath.substringAfterLast('.', "").lowercase()
        val boundaries = mutableListOf<Boundary>()

        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("//") || trimmed.startsWith("#") && language != CodeLanguage.MARKDOWN) {
                return@forEachIndexed
            }
            val found: Pair<ChunkKind, String>? = when {
                ext in setOf("kt", "kts") -> {
                    kotlinClass.find(line)?.groupValues?.getOrNull(1)?.let { ChunkKind.CLASS to it }
                        ?: kotlinFun.find(line)?.groupValues?.getOrNull(1)?.let { ChunkKind.FUNCTION to it }
                }
                ext == "java" -> {
                    javaClass.find(line)?.groupValues?.getOrNull(1)?.let { ChunkKind.CLASS to it }
                        ?: javaMethod.find(line)?.groupValues?.getOrNull(1)?.takeIf { it !in stopWords }?.let { ChunkKind.FUNCTION to it }
                }
                language == CodeLanguage.PYTHON -> {
                    pyClass.find(line)?.groupValues?.getOrNull(1)?.let { ChunkKind.CLASS to it }
                        ?: pyDef.find(line)?.groupValues?.getOrNull(1)?.let { ChunkKind.FUNCTION to it }
                }
                language == CodeLanguage.JAVASCRIPT || ext in setOf("ts", "tsx", "jsx") -> {
                    jsClass.find(line)?.groupValues?.getOrNull(1)?.let { ChunkKind.CLASS to it }
                        ?: jsFun.find(line)?.let { m ->
                            val name = m.groupValues.drop(1).firstOrNull { it.isNotBlank() }
                            name?.let { ChunkKind.FUNCTION to it }
                        }
                }
                language == CodeLanguage.C || language == CodeLanguage.CPP -> {
                    cFunc.find(line)?.groupValues?.getOrNull(1)?.takeIf { it !in stopWords }?.let { ChunkKind.FUNCTION to it }
                }
                language == CodeLanguage.LUA -> {
                    luaFun.find(line)?.groupValues?.getOrNull(1)?.let { ChunkKind.FUNCTION to it }
                }
                language == CodeLanguage.MARKDOWN -> {
                    mdHeading.find(line)?.groupValues?.getOrNull(2)?.trim()?.let { ChunkKind.SECTION to it }
                }
                else -> null
            }

            if (found != null) {
                boundaries += Boundary(idx, found.first, found.second)
            }
        }
        return boundaries
    }

    private fun extractImports(lines: List<String>, filePath: String, language: CodeLanguage): List<String> {
        val ext = filePath.substringAfterLast('.', "").lowercase()
        val out = linkedSetOf<String>()
        for (line in lines.take(120)) {
            when {
                ext in setOf("kt", "kts", "java") -> kotlinImport.find(line)?.groupValues?.getOrNull(1)?.let { out += it }
                language == CodeLanguage.PYTHON -> pyImport.find(line)?.let { m ->
                    val imp = m.groupValues.drop(1).firstOrNull { it.isNotBlank() }
                    imp?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.forEach { out += it }
                }
                language == CodeLanguage.JAVASCRIPT || ext in setOf("ts", "tsx", "jsx") -> {
                    jsImport.find(line)?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }?.let { out += it }
                }
                language == CodeLanguage.C || language == CodeLanguage.CPP -> {
                    cInclude.find(line)?.groupValues?.getOrNull(1)?.let { out += it }
                }
            }
        }
        return out.toList()
    }

    private fun sliceFixedWindows(
        projectKey: String,
        filePath: String,
        fileUriString: String,
        languageId: String,
        lines: List<String>,
        imports: List<String>,
        startIndex: Int,
        endIndex: Int,
        kind: ChunkKind,
        symbolName: String?,
    ): List<CodeChunk> {
        val out = mutableListOf<CodeChunk>()
        var cursor = startIndex
        while (cursor <= endIndex) {
            val winEnd = (cursor + MAX_CHUNK_LINES - 1).coerceAtMost(endIndex)
            val text = lines.subList(cursor, winEnd + 1).joinToString("\n")
            if (text.isNotBlank()) {
                out += CodeChunk(
                    projectKey = projectKey,
                    filePath = filePath,
                    fileUriString = fileUriString,
                    languageId = languageId,
                    kind = kind,
                    symbolName = symbolName,
                    imports = imports,
                    references = extractReferences(text, symbolName),
                    startLine = cursor + 1,
                    endLine = winEnd + 1,
                    content = text,
                )
            }
            if (winEnd == endIndex) break
            cursor = (winEnd + 1 - OVERLAP_LINES).coerceAtLeast(cursor + 1)
        }
        return out
    }

    private fun extractReferences(text: String, ownSymbol: String?): List<String> {
        val refs = linkedSetOf<String>()
        for (m in identifierRegex.findAll(text)) {
            val token = m.groupValues[1]
            val lower = token.lowercase()
            if (lower !in stopWords && token != ownSymbol) {
                refs += token
                if (refs.size >= 40) break
            }
        }
        return refs.toList()
    }
}
