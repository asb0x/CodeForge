package io.codeforge.android.core.editor

import io.codeforge.android.core.storage.CodeLanguage

data class EditorTabState(
    val uriString: String,
    val fileName: String,
    val relativePath: String,
    val language: CodeLanguage,
    val content: String,
    val savedContent: String,
    val cursorLine: Int = 0,
    val cursorColumn: Int = 0,
    val isDirty: Boolean = false,
)

data class DocumentSymbol(
    val name: String,
    val kind: String,
    val line: Int,
)

data class SymbolRailKey(
    val label: String,
    val insertText: String,
    val caretOffsetBack: Int = 0,
    val contentDescription: String,
    val action: RailAction = RailAction.INSERT,
)

enum class RailAction {
    INSERT,
    TAB,
    UNDO,
    REDO,
}

object EditorSymbolExtractor {
    private val pythonDef = Regex("""^\s*(?:async\s+)?(?:def|class)\s+([a-zA-Z_][a-zA-Z0-9_]*)""")
    private val jsFunc = Regex("""^\s*(?:export\s+)?(?:async\s+)?(?:function|class)\s+([a-zA-Z_$][a-zA-Z0-9_$]*)""")
    private val luaFunc = Regex("""^\s*(?:local\s+)?function\s+([a-zA-Z_][a-zA-Z0-9_.:]*)""")
    private val cFunc = Regex("""^\s*(?:[a-zA-Z_][a-zA-Z0-9_*\s]+)\s+([a-zA-Z_][a-zA-Z0-9_]*)\s*\([^;]*\)\s*\{?""")

    fun extractSymbols(content: String, language: CodeLanguage): List<DocumentSymbol> {
        val pattern = when (language) {
            CodeLanguage.PYTHON -> pythonDef
            CodeLanguage.JAVASCRIPT -> jsFunc
            CodeLanguage.LUA -> luaFunc
            CodeLanguage.C, CodeLanguage.CPP -> cFunc
            else -> return emptyList()
        }
        val out = mutableListOf<DocumentSymbol>()
        content.lineSequence().forEachIndexed { idx, line ->
            val match = pattern.find(line) ?: return@forEachIndexed
            val name = match.groupValues.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return@forEachIndexed
            val kind = if ("class" in line) "class" else "fn"
            out += DocumentSymbol(name = name, kind = kind, line = idx + 1)
        }
        return out
    }
}

object SmartSymbolRailCatalog {
    private val keyTab = SymbolRailKey("TAB", "\t", 0, "Insert indentation", RailAction.TAB)
    private val keyBrace = SymbolRailKey("{}", "{}", 1, "Insert curly braces")
    private val keyParen = SymbolRailKey("()", "()", 1, "Insert parentheses")
    private val keyBracket = SymbolRailKey("[]", "[]", 1, "Insert square brackets")
    private val keyColon = SymbolRailKey(":", ":", 0, "Insert colon")
    private val keySemi = SymbolRailKey(";", ";", 0, "Insert semicolon")
    private val keyEquals = SymbolRailKey("=", "=", 0, "Insert equals")
    private val keyArrow = SymbolRailKey("->", "->", 0, "Insert arrow")
    private val keyFatArrow = SymbolRailKey("=>", "=>", 0, "Insert fat arrow")
    private val keyQuote = SymbolRailKey("\"\"", "\"\"", 1, "Insert double quotes")
    private val keySlash = SymbolRailKey("/", "/", 0, "Insert slash")
    private val keyTag = SymbolRailKey("<>", "<>", 1, "Insert angle brackets")
    private val keyUndo = SymbolRailKey("Undo", "", 0, "Undo last edit", RailAction.UNDO)
    private val keyRedo = SymbolRailKey("Redo", "", 0, "Redo edit", RailAction.REDO)

    fun keysFor(language: CodeLanguage): List<SymbolRailKey> = when (language) {
        CodeLanguage.PYTHON -> listOf(
            keyTab, keyColon, keyParen, keyBracket, keyQuote, keyEquals,
            keyBrace, keyArrow, keySlash, keySemi, keyUndo, keyRedo,
        )
        CodeLanguage.C, CodeLanguage.CPP -> listOf(
            keyTab, keySemi, keyBrace, keyParen, keyBracket, keyArrow,
            keyEquals, keyQuote, keySlash, keyColon, keyUndo, keyRedo,
        )
        CodeLanguage.JAVASCRIPT -> listOf(
            keyTab, keySemi, keyBrace, keyParen, keyFatArrow, keyBracket,
            keyQuote, keyEquals, keySlash, keyColon, keyUndo, keyRedo,
        )
        CodeLanguage.HTML -> listOf(
            keyTab, keyTag, keySlash, keyEquals, keyQuote, keyBrace,
            keyParen, keyBracket, keyColon, keySemi, keyUndo, keyRedo,
        )
        else -> listOf(
            keyTab, keyBrace, keyParen, keyBracket, keyColon, keySemi,
            keyEquals, keyArrow, keyQuote, keySlash, keyUndo, keyRedo,
        )
    }

    /**
     * Converts horizontal/vertical drag deltas on the Symbol Rail into discrete cursor steps:
     * 1 character per ~12 dp horizontally (accelerated at higher velocities), with a 2-line vertical
     * threshold before moving vertically.
     */
    fun computeSwipeCursorDelta(
        accumulatedDxDp: Float,
        accumulatedDyDp: Float,
        velocityDpPerSec: Float = 0f,
    ): SwipeCursorResult {
        val stepDp = when {
            kotlin.math.abs(velocityDpPerSec) > 1200f -> 6f
            kotlin.math.abs(velocityDpPerSec) > 650f -> 9f
            else -> 12f
        }
        val colSteps = (accumulatedDxDp / stepDp).toInt()
        val verticalThresholdDp = 28f
        val lineSteps = if (kotlin.math.abs(accumulatedDyDp) >= verticalThresholdDp) {
            (accumulatedDyDp / verticalThresholdDp).toInt()
        } else {
            0
        }
        return SwipeCursorResult(
            columnDelta = colSteps,
            lineDelta = lineSteps,
            remainderDxDp = accumulatedDxDp - colSteps * stepDp,
            remainderDyDp = if (lineSteps != 0) accumulatedDyDp - lineSteps * verticalThresholdDp else accumulatedDyDp,
        )
    }
}

data class SwipeCursorResult(
    val columnDelta: Int,
    val lineDelta: Int,
    val remainderDxDp: Float,
    val remainderDyDp: Float,
)
