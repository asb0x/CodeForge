package io.codeforge.android.core.editor

import androidx.compose.ui.graphics.toArgb
import io.codeforge.android.core.designsystem.CodeForgeColors
import io.codeforge.android.core.designsystem.TextMateThemeGenerator
import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import org.eclipse.tm4e.core.registry.IThemeSource

/**
 * Applies [CodeForgeColors] onto sora-editor's [EditorColorScheme] and updates [ThemeRegistry]
 * with matching TextMate token colors.
 */
object CodeForgeEditorColorSchemeFactory {
    fun buildScheme(colors: CodeForgeColors): EditorColorScheme {
        syncTextMateTheme(colors)
        val scheme = runCatching {
            TextMateColorScheme.create(ThemeRegistry.getInstance())
        }.getOrElse {
            object : EditorColorScheme(true) {}
        }
        applyColors(scheme, colors)
        return scheme
    }

    fun applyColors(scheme: EditorColorScheme, colors: CodeForgeColors) {
        scheme.setColor(EditorColorScheme.WHOLE_BACKGROUND, colors.background.toArgb())
        scheme.setColor(EditorColorScheme.LINE_NUMBER_BACKGROUND, colors.surfaceDim.toArgb())
        scheme.setColor(EditorColorScheme.LINE_NUMBER, colors.editorLineNumber.toArgb())
        scheme.setColor(EditorColorScheme.LINE_NUMBER_CURRENT, colors.primary.toArgb())
        scheme.setColor(EditorColorScheme.LINE_DIVIDER, colors.outline.toArgb())
        scheme.setColor(EditorColorScheme.CURRENT_LINE, colors.editorCurrentLine.toArgb())
        scheme.setColor(EditorColorScheme.CURRENT_ROW_BORDER, colors.outline.copy(alpha = 0.45f).toArgb())
        scheme.setColor(EditorColorScheme.TEXT_NORMAL, colors.onSurface.toArgb())
        scheme.setColor(EditorColorScheme.IDENTIFIER_NAME, colors.onSurface.toArgb())
        scheme.setColor(EditorColorScheme.IDENTIFIER_VAR, colors.onSurface.toArgb())
        scheme.setColor(EditorColorScheme.KEYWORD, colors.syntaxKeyword.toArgb())
        scheme.setColor(EditorColorScheme.LITERAL, colors.syntaxString.toArgb())
        scheme.setColor(EditorColorScheme.COMMENT, colors.syntaxComment.toArgb())
        scheme.setColor(EditorColorScheme.FUNCTION_NAME, colors.syntaxFunction.toArgb())
        scheme.setColor(EditorColorScheme.OPERATOR, colors.syntaxOperator.toArgb())
        scheme.setColor(EditorColorScheme.ANNOTATION, colors.syntaxType.toArgb())
        scheme.setColor(EditorColorScheme.HTML_TAG, colors.syntaxKeyword.toArgb())
        scheme.setColor(EditorColorScheme.ATTRIBUTE_NAME, colors.syntaxType.toArgb())
        scheme.setColor(EditorColorScheme.ATTRIBUTE_VALUE, colors.syntaxString.toArgb())
        scheme.setColor(EditorColorScheme.SELECTION_INSERT, colors.primary.toArgb())
        scheme.setColor(EditorColorScheme.SELECTION_HANDLE, colors.primary.toArgb())
        scheme.setColor(EditorColorScheme.SELECTED_TEXT_BACKGROUND, colors.editorSelection.toArgb())
        scheme.setColor(EditorColorScheme.HIGHLIGHTED_DELIMITERS_BACKGROUND, colors.editorSelection.toArgb())
        scheme.setColor(EditorColorScheme.HIGHLIGHTED_DELIMITERS_FOREGROUND, colors.warning.toArgb())
        scheme.setColor(EditorColorScheme.HIGHLIGHTED_DELIMITERS_UNDERLINE, colors.primary.toArgb())
        scheme.setColor(EditorColorScheme.MATCHED_TEXT_BACKGROUND, colors.primary.copy(alpha = 0.25f).toArgb())
        scheme.setColor(EditorColorScheme.MATCHED_TEXT_BORDER, colors.primary.toArgb())
        scheme.setColor(EditorColorScheme.BLOCK_LINE, colors.outline.toArgb())
        scheme.setColor(EditorColorScheme.BLOCK_LINE_CURRENT, colors.primary.copy(alpha = 0.6f).toArgb())
        scheme.setColor(EditorColorScheme.STICKY_SCROLL_DIVIDER, colors.outline.toArgb())
        scheme.setColor(EditorColorScheme.SCROLL_BAR_THUMB, colors.outline.toArgb())
        scheme.setColor(EditorColorScheme.SCROLL_BAR_THUMB_PRESSED, colors.primary.toArgb())
        scheme.setColor(EditorColorScheme.SCROLL_BAR_TRACK, colors.surfaceDim.toArgb())
        scheme.setColor(EditorColorScheme.COMPLETION_WND_BACKGROUND, colors.surface.toArgb())
        scheme.setColor(EditorColorScheme.COMPLETION_WND_CORNER, colors.outline.toArgb())
        scheme.setColor(EditorColorScheme.COMPLETION_WND_TEXT_PRIMARY, colors.onSurface.toArgb())
        scheme.setColor(EditorColorScheme.COMPLETION_WND_TEXT_SECONDARY, colors.onSurfaceVariant.toArgb())
        scheme.setColor(EditorColorScheme.COMPLETION_WND_TEXT_MATCHED, colors.primary.toArgb())
        scheme.setColor(EditorColorScheme.COMPLETION_WND_ITEM_CURRENT, colors.editorSelection.toArgb())
        scheme.setColor(EditorColorScheme.PROBLEM_ERROR, colors.error.toArgb())
        scheme.setColor(EditorColorScheme.PROBLEM_WARNING, colors.warning.toArgb())
        scheme.setColor(EditorColorScheme.PROBLEM_TYPO, colors.primary.toArgb())
    }

    fun syncTextMateTheme(colors: CodeForgeColors) {
        val json = TextMateThemeGenerator.generateJson(colors)
        val source = IThemeSource.fromInputStream(
            json.byteInputStream(Charsets.UTF_8),
            "${colors.themeId.storageKey}.json",
            Charsets.UTF_8,
        )
        val registry = ThemeRegistry.getInstance()
        val model = ThemeModel(source, colors.themeId.storageKey).apply { isDark = true }
        runCatching {
            registry.loadTheme(model, true)
        }
    }
}
