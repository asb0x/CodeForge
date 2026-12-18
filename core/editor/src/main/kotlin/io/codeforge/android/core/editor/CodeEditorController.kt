package io.codeforge.android.core.editor

import io.codeforge.android.core.storage.CodeLanguage
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorSearcher
import io.github.rosemoe.sora.widget.SelectionMovement
import java.lang.ref.WeakReference

data class EditorSelectionInfo(
    val selectedText: String,
    val startLineOneBased: Int,
    val startColumnOneBased: Int,
    val endLineOneBased: Int,
    val endColumnOneBased: Int,
)

/**
 * Imperative bridge between Compose state and the active sora-editor [CodeEditor] instance.
 * Survives recompositions and holds only a [WeakReference] to the underlying View.
 */
class CodeEditorController {
    private var editorRef: WeakReference<CodeEditor>? = null
    private var boundUriString: String? = null
    private var suppressingContentCallbacks = false

    fun attach(editor: CodeEditor) {
        editorRef = WeakReference(editor)
    }

    fun detach(editor: CodeEditor) {
        if (editorRef?.get() === editor) {
            editorRef = null
            boundUriString = null
        }
    }

    fun isSuppressingCallbacks(): Boolean = suppressingContentCallbacks

    fun bindTabIfNeeded(
        editor: CodeEditor,
        tab: EditorTabState?,
        languageFactory: (CodeLanguage) -> io.github.rosemoe.sora.lang.Language,
    ) {
        if (tab == null) {
            if (boundUriString != null) {
                suppressingContentCallbacks = true
                editor.setText("")
                suppressingContentCallbacks = false
                boundUriString = null
            }
            return
        }
        if (boundUriString == tab.uriString) return

        suppressingContentCallbacks = true
        try {
            editor.setEditorLanguage(languageFactory(tab.language))
            editor.setText(tab.content)
            val lineCount = editor.text.lineCount
            val safeLine = tab.cursorLine.coerceIn(0, (lineCount - 1).coerceAtLeast(0))
            val lineLen = editor.text.getColumnCount(safeLine)
            val safeCol = tab.cursorColumn.coerceIn(0, lineLen)
            editor.setSelection(safeLine, safeCol, true)
            boundUriString = tab.uriString
        } finally {
            suppressingContentCallbacks = false
        }
    }

    fun currentText(): String? = editorRef?.get()?.text?.toString()

    fun currentCursor(): Pair<Int, Int> {
        val cursor = editorRef?.get()?.cursor ?: return 0 to 0
        return cursor.leftLine to cursor.leftColumn
    }

    fun selectionInfo(): EditorSelectionInfo? {
        val editor = editorRef?.get() ?: return null
        val cursor = editor.cursor
        if (!cursor.isSelected) return null
        val left = cursor.left
        val right = cursor.right
        if (right <= left) return null
        val text = editor.text.subSequence(left, right).toString()
        if (text.isEmpty()) return null
        return EditorSelectionInfo(
            selectedText = text,
            startLineOneBased = cursor.leftLine + 1,
            startColumnOneBased = cursor.leftColumn + 1,
            endLineOneBased = cursor.rightLine + 1,
            endColumnOneBased = cursor.rightColumn + 1,
        )
    }

    fun replaceDocumentText(uriString: String, newContent: String) {
        val editor = editorRef?.get() ?: return
        if (boundUriString != uriString) return
        val line = editor.cursor.leftLine
        val col = editor.cursor.leftColumn
        suppressingContentCallbacks = true
        try {
            editor.setText(newContent)
            val safeLine = line.coerceIn(0, (editor.text.lineCount - 1).coerceAtLeast(0))
            val safeCol = col.coerceIn(0, editor.text.getColumnCount(safeLine))
            editor.setSelection(safeLine, safeCol, false)
        } finally {
            suppressingContentCallbacks = false
        }
    }

    fun insertRailKey(key: SymbolRailKey, tabWidth: Int) {
        val editor = editorRef?.get() ?: return
        when (key.action) {
            RailAction.UNDO -> editor.undo()
            RailAction.REDO -> editor.redo()
            RailAction.TAB -> {
                val spaces = " ".repeat(tabWidth.coerceIn(2, 8))
                editor.commitText(spaces)
            }
            RailAction.INSERT -> {
                editor.commitText(key.insertText)
                if (key.caretOffsetBack > 0) {
                    repeat(key.caretOffsetBack) {
                        editor.moveSelection(SelectionMovement.LEFT)
                    }
                }
            }
        }
    }

    /**
     * Moves the cursor by discrete column and line deltas. Returns `true` if the active line changed.
     */
    fun moveCursorBy(columnDelta: Int, lineDelta: Int): Boolean {
        val editor = editorRef?.get() ?: return false
        val startLine = editor.cursor.leftLine
        if (columnDelta > 0) {
            repeat(columnDelta) { editor.moveSelection(SelectionMovement.RIGHT) }
        } else if (columnDelta < 0) {
            repeat(-columnDelta) { editor.moveSelection(SelectionMovement.LEFT) }
        }
        if (lineDelta > 0) {
            repeat(lineDelta) { editor.moveSelection(SelectionMovement.DOWN) }
        } else if (lineDelta < 0) {
            repeat(-lineDelta) { editor.moveSelection(SelectionMovement.UP) }
        }
        return editor.cursor.leftLine != startLine
    }

    fun jumpTo(lineOneBased: Int, columnOneBased: Int = 1) {
        val editor = editorRef?.get() ?: return
        val maxLine = (editor.text.lineCount - 1).coerceAtLeast(0)
        val line = (lineOneBased - 1).coerceIn(0, maxLine)
        val col = (columnOneBased - 1).coerceIn(0, editor.text.getColumnCount(line))
        editor.setSelection(line, col, true)
        editor.ensurePositionVisible(line, col, false)
    }

    fun toggleLineComment(language: CodeLanguage) {
        val editor = editorRef?.get() ?: return
        val prefix = when (language) {
            CodeLanguage.PYTHON, CodeLanguage.SHELL -> "# "
            CodeLanguage.LUA -> "-- "
            CodeLanguage.HTML -> "<!-- "
            else -> "// "
        }
        val suffix = if (language == CodeLanguage.HTML) " -->" else ""
        val cursor = editor.cursor
        val line = cursor.leftLine
        val text = editor.text.getLineString(line)
        val trimmed = text.trimStart()
        val leadingSpaces = text.length - trimmed.length
        if (trimmed.startsWith(prefix.trim())) {
            val removeLen = if (trimmed.startsWith(prefix)) prefix.length else prefix.trim().length
            editor.text.delete(line, leadingSpaces, line, leadingSpaces + removeLen)
            if (suffix.isNotEmpty() && text.endsWith(suffix)) {
                val len = editor.text.getColumnCount(line)
                editor.text.delete(line, len - suffix.length, line, len)
            }
        } else {
            editor.text.insert(line, leadingSpaces, prefix)
            if (suffix.isNotEmpty()) {
                val len = editor.text.getColumnCount(line)
                editor.text.insert(line, len, suffix)
            }
        }
    }

    fun undo() {
        editorRef?.get()?.undo()
    }

    fun redo() {
        editorRef?.get()?.redo()
    }

    fun canUndo(): Boolean = editorRef?.get()?.canUndo() ?: false

    fun canRedo(): Boolean = editorRef?.get()?.canRedo() ?: false

    fun search(query: String, useRegex: Boolean, caseSensitive: Boolean) {
        val searcher = editorRef?.get()?.searcher ?: return
        if (query.isEmpty()) {
            searcher.stopSearch()
            return
        }
        val type = if (useRegex) {
            EditorSearcher.SearchOptions.TYPE_REGULAR_EXPRESSION
        } else {
            EditorSearcher.SearchOptions.TYPE_NORMAL
        }
        searcher.search(query, EditorSearcher.SearchOptions(type, !caseSensitive))
    }

    fun findNext() {
        editorRef?.get()?.searcher?.gotoNext()
    }

    fun findPrevious() {
        editorRef?.get()?.searcher?.gotoPrevious()
    }

    fun replaceCurrent(replacement: String) {
        editorRef?.get()?.searcher?.replaceCurrentMatch(replacement)
    }

    fun replaceAll(replacement: String) {
        editorRef?.get()?.searcher?.replaceAll(replacement)
    }

    fun stopSearch() {
        editorRef?.get()?.searcher?.stopSearch()
    }
}
