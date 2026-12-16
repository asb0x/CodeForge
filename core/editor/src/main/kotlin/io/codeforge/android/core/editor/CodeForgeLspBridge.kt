package io.codeforge.android.core.editor

import io.codeforge.android.core.storage.CodeLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

enum class DiagnosticSeverity { ERROR, WARNING, INFO }

data class DiagnosticItem(
    val fileUriString: String,
    val fileName: String,
    val line: Int,
    val column: Int,
    val severity: DiagnosticSeverity,
    val message: String,
    val source: String = "CodeForge",
)

enum class LspConnectionStatus {
    BUILT_IN_ACTIVE,
    CONNECTING,
    CONNECTED,
    ERROR,
}

data class LspStatusState(
    val status: LspConnectionStatus = LspConnectionStatus.BUILT_IN_ACTIVE,
    val serverLabel: String = "Built-in Local Analyzer",
    val externalHost: String = "127.0.0.1",
    val externalPort: Int = 2087,
    val lastError: String? = null,
)

/**
 * Pluggable language server contract. Defaults to offline built-in syntax & bracket diagnostics,
 * while permitting optional external LSP servers over TCP (e.g. Termux pylsp / clangd).
 */
interface LanguageServerProvider {
    val status: StateFlow<LspStatusState>
    val diagnostics: StateFlow<List<DiagnosticItem>>
    fun analyzeBuffer(fileUriString: String, fileName: String, language: CodeLanguage, text: String)
    fun clearDiagnosticsFor(fileUriString: String)
}

@Singleton
class BuiltInLanguageServerProvider @Inject constructor() : LanguageServerProvider {
    private val _status = MutableStateFlow(LspStatusState())
    override val status: StateFlow<LspStatusState> = _status.asStateFlow()

    private val _diagnostics = MutableStateFlow<List<DiagnosticItem>>(emptyList())
    override val diagnostics: StateFlow<List<DiagnosticItem>> = _diagnostics.asStateFlow()

    override fun analyzeBuffer(
        fileUriString: String,
        fileName: String,
        language: CodeLanguage,
        text: String,
    ) {
        val found = analyzeDelimitersAndSyntax(fileUriString, fileName, language, text)
        val retained = _diagnostics.value.filterNot { it.fileUriString == fileUriString }
        _diagnostics.value = retained + found
    }

    override fun clearDiagnosticsFor(fileUriString: String) {
        _diagnostics.value = _diagnostics.value.filterNot { it.fileUriString == fileUriString }
    }

    fun updateExternalStatus(state: LspStatusState) {
        _status.value = state
    }

    companion object {
        fun analyzeDelimitersAndSyntax(
            fileUriString: String,
            fileName: String,
            language: CodeLanguage,
            text: String,
        ): List<DiagnosticItem> {
            if (language == CodeLanguage.PLAIN_TEXT || language == CodeLanguage.MARKDOWN) {
                return emptyList()
            }
            val results = mutableListOf<DiagnosticItem>()
            val stack = ArrayDeque<Triple<Char, Int, Int>>()
            val matching = mapOf(')' to '(', ']' to '[', '}' to '{')
            var inSingleQuote = false
            var inDoubleQuote = false
            var escaped = false
            var line = 1
            var col = 0

            for (ch in text) {
                if (ch == '\n') {
                    if (inSingleQuote || inDoubleQuote) {
                        inSingleQuote = false
                        inDoubleQuote = false
                    }
                    line++
                    col = 0
                    escaped = false
                    continue
                }
                col++
                if (escaped) {
                    escaped = false
                    continue
                }
                if (ch == '\\' && (inSingleQuote || inDoubleQuote)) {
                    escaped = true
                    continue
                }
                if (ch == '\'' && !inDoubleQuote) {
                    inSingleQuote = !inSingleQuote
                    continue
                }
                if (ch == '"' && !inSingleQuote) {
                    inDoubleQuote = !inDoubleQuote
                    continue
                }
                if (inSingleQuote || inDoubleQuote) continue

                when (ch) {
                    '(', '[', '{' -> stack.addLast(Triple(ch, line, col))
                    ')', ']', '}' -> {
                        val expected = matching[ch]
                        val top = stack.lastOrNull()
                        if (top == null || top.first != expected) {
                            results += DiagnosticItem(
                                fileUriString = fileUriString,
                                fileName = fileName,
                                line = line,
                                column = col,
                                severity = DiagnosticSeverity.ERROR,
                                message = "Unmatched closing '$ch'",
                            )
                        } else {
                            stack.removeLast()
                        }
                    }
                }
            }

            for ((openChar, openLine, openCol) in stack) {
                results += DiagnosticItem(
                    fileUriString = fileUriString,
                    fileName = fileName,
                    line = openLine,
                    column = openCol,
                    severity = DiagnosticSeverity.ERROR,
                    message = "Unclosed '$openChar'",
                )
            }
            return results.take(50)
        }
    }
}
