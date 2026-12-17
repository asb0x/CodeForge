package io.codeforge.android.core.editor

import android.content.Context
import android.util.Log
import com.itsaky.androidide.treesitter.c.TSLanguageC
import com.itsaky.androidide.treesitter.cpp.TSLanguageCpp
import com.itsaky.androidide.treesitter.json.TSLanguageJson
import com.itsaky.androidide.treesitter.python.TSLanguagePython
import dagger.hilt.android.qualifiers.ApplicationContext
import io.codeforge.android.core.storage.CodeLanguage
import io.github.rosemoe.sora.editor.ts.LocalsCaptureSpec
import io.github.rosemoe.sora.editor.ts.TsLanguage
import io.github.rosemoe.sora.editor.ts.TsLanguageSpec
import io.github.rosemoe.sora.lang.EmptyLanguage
import io.github.rosemoe.sora.lang.Language
import io.github.rosemoe.sora.lang.styling.TextStyle
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.langs.textmate.registry.FileProviderRegistry
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.langs.textmate.registry.provider.AssetsFileResolver
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Provides sora-editor [Language] instances backed by Tree-sitter for supported native grammars
 * (Python, C, C++, JSON) and TextMate grammars for all remaining languages.
 */
@Singleton
class LanguageSupportManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    @Volatile
    private var initialized = false

    fun ensureInitialized() {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            FileProviderRegistry.getInstance().addFileProvider(AssetsFileResolver(context.assets))
            runCatching {
                GrammarRegistry.getInstance().loadGrammars("textmate/languages.json")
            }
            initialized = true
        }
    }

    fun createLanguage(
        language: CodeLanguage,
        tabWidth: Int = 4,
        preferTreeSitter: Boolean = true,
    ): Language {
        ensureInitialized()
        if (preferTreeSitter) {
            createTreeSitterLanguage(language)?.let { return it }
        }
        return createTextMateLanguage(language, tabWidth)
    }

    fun createTextMateLanguage(language: CodeLanguage, tabWidth: Int = 4): Language {
        ensureInitialized()
        if (language == CodeLanguage.PLAIN_TEXT) return EmptyLanguage()
        return runCatching {
            TextMateLanguage.create(
                language.textMateScope,
                GrammarRegistry.getInstance(),
                ThemeRegistry.getInstance(),
                true,
            ).apply {
                setTabSize(tabWidth)
                useTab(false)
                setCompleterKeywords(keywordsFor(language))
            }
        }.getOrElse { EmptyLanguage() }
    }

    fun createTreeSitterLanguage(language: CodeLanguage): TsLanguage? {
        val (tsLang, folder) = when (language) {
            CodeLanguage.PYTHON -> runCatching { TSLanguagePython.getInstance() }.getOrNull() to "python"
            CodeLanguage.C -> runCatching { TSLanguageC.getInstance() }.getOrNull() to "c"
            CodeLanguage.CPP -> runCatching { TSLanguageCpp.getInstance() }.getOrNull() to "cpp"
            CodeLanguage.JSON -> runCatching { TSLanguageJson.getInstance() }.getOrNull() to "json"
            else -> null to ""
        }
        if (tsLang == null) return null

        return runCatching {
            val highlights = readAsset("treesitter/$folder/highlights.scm")
            val blocks = readAsset("treesitter/$folder/blocks.scm")
            val brackets = readAsset("treesitter/$folder/brackets.scm")
            val spec = TsLanguageSpec(
                language = tsLang,
                highlightScmSource = highlights,
                localsScmSource = "",
                codeBlocksScmSource = blocks,
                bracketsScmSource = brackets,
                localsCaptureSpec = LocalsCaptureSpec.DEFAULT,
            )
            TsLanguage(spec, false) {
                TextStyle.makeStyle(EditorColorScheme.COMMENT, 0, false, true, false).applyTo("comment")
                TextStyle.makeStyle(EditorColorScheme.KEYWORD, 0, true, false, false).applyTo("keyword")
                TextStyle.makeStyle(EditorColorScheme.LITERAL).applyTo(arrayOf("string", "number", "constant.builtin"))
                TextStyle.makeStyle(EditorColorScheme.FUNCTION_NAME).applyTo(arrayOf("function", "function.call"))
                TextStyle.makeStyle(EditorColorScheme.ANNOTATION).applyTo("type")
                TextStyle.makeStyle(EditorColorScheme.OPERATOR).applyTo("operator")
            }
        }.onFailure { err ->
            Log.w("LanguageSupport", "Tree-sitter init failed for $language; falling back to TextMate", err)
        }.getOrNull()
    }

    private fun readAsset(path: String): String = runCatching {
        context.assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }.getOrDefault("")

    fun keywordsFor(language: CodeLanguage): Array<String> = when (language) {
        CodeLanguage.PYTHON -> arrayOf(
            "def", "class", "return", "if", "elif", "else", "for", "while", "import", "from", "as",
            "with", "try", "except", "finally", "raise", "yield", "lambda", "async", "await",
            "True", "False", "None", "print", "len", "range", "enumerate", "isinstance",
        )
        CodeLanguage.C, CodeLanguage.CPP -> arrayOf(
            "int", "void", "char", "float", "double", "struct", "enum", "typedef", "const", "static",
            "return", "if", "else", "for", "while", "switch", "case", "break", "continue", "sizeof",
            "printf", "malloc", "free", "NULL", "class", "namespace", "template", "auto", "nullptr",
        )
        CodeLanguage.JAVASCRIPT -> arrayOf(
            "const", "let", "var", "function", "return", "if", "else", "for", "while", "class",
            "import", "export", "async", "await", "try", "catch", "console", "Promise", "Array", "JSON",
        )
        CodeLanguage.LUA -> arrayOf(
            "local", "function", "end", "return", "if", "then", "elseif", "else", "for", "in",
            "while", "do", "repeat", "until", "true", "false", "nil", "print", "pairs", "ipairs",
        )
        CodeLanguage.HTML -> arrayOf(
            "html", "head", "body", "div", "span", "main", "section", "header", "footer",
            "script", "style", "link", "meta", "title", "button", "input", "form",
        )
        CodeLanguage.SHELL -> arrayOf(
            "if", "then", "elif", "else", "fi", "for", "do", "done", "while", "case", "esac",
            "export", "local", "echo", "printf", "exit",
        )
        else -> emptyArray()
    }
}
