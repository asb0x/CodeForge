package io.codeforge.android.core.designsystem

import androidx.compose.ui.graphics.toArgb

/**
 * Generates TextMate JSON themes and integer color tokens aligned with [CodeForgeColors]
 * so sora-editor and Compose share identical palettes.
 */
object TextMateThemeGenerator {
    fun toHexRgb(color: androidx.compose.ui.graphics.Color): String {
        val argb = color.toArgb() and 0x00FFFFFF
        return "#%06X".format(argb)
    }

    fun generateJson(colors: CodeForgeColors): String {
        val bg = toHexRgb(colors.background)
        val fg = toHexRgb(colors.onSurface)
        val sel = toHexRgb(colors.editorSelection)
        val cur = toHexRgb(colors.editorCurrentLine)
        val ln = toHexRgb(colors.editorLineNumber)
        val kw = toHexRgb(colors.syntaxKeyword)
        val str = toHexRgb(colors.syntaxString)
        val num = toHexRgb(colors.syntaxNumber)
        val cmt = toHexRgb(colors.syntaxComment)
        val fn = toHexRgb(colors.syntaxFunction)
        val typ = toHexRgb(colors.syntaxType)
        val op = toHexRgb(colors.syntaxOperator)
        val err = toHexRgb(colors.error)

        return """
        {
          "name": "${colors.themeId.displayName}",
          "type": "dark",
          "colors": {
            "editor.background": "$bg",
            "editor.foreground": "$fg",
            "editor.selectionBackground": "$sel",
            "editor.lineHighlightBackground": "$cur",
            "editorLineNumber.foreground": "$ln",
            "editorCursor.foreground": "${toHexRgb(colors.primary)}",
            "editorError.foreground": "$err"
          },
          "tokenColors": [
            { "scope": ["comment", "punctuation.definition.comment"], "settings": { "foreground": "$cmt", "fontStyle": "italic" } },
            { "scope": ["keyword", "storage.type", "storage.modifier"], "settings": { "foreground": "$kw" } },
            { "scope": ["string", "string.quoted"], "settings": { "foreground": "$str" } },
            { "scope": ["constant.numeric", "constant.language"], "settings": { "foreground": "$num" } },
            { "scope": ["entity.name.function", "support.function"], "settings": { "foreground": "$fn" } },
            { "scope": ["entity.name.type", "support.type", "support.class"], "settings": { "foreground": "$typ" } },
            { "scope": ["keyword.operator", "punctuation"], "settings": { "foreground": "$op" } },
            { "scope": ["variable", "identifier"], "settings": { "foreground": "$fg" } }
          ]
        }
        """.trimIndent()
    }
}
