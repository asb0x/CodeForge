package io.codeforge.android.core.editor

import io.codeforge.android.core.storage.CodeLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorLogicTest {
    @Test
    fun `symbol rail reorders keys per language`() {
        val pyKeys = SmartSymbolRailCatalog.keysFor(CodeLanguage.PYTHON)
        val cKeys = SmartSymbolRailCatalog.keysFor(CodeLanguage.C)
        assertEquals(":", pyKeys[1].label)
        assertEquals(";", cKeys[1].label)
        assertEquals("{}", cKeys[2].label)
    }

    @Test
    fun `swipe cursor delta converts 12dp horizontal step and vertical threshold`() {
        val step = SmartSymbolRailCatalog.computeSwipeCursorDelta(
            accumulatedDxDp = 26f,
            accumulatedDyDp = 10f,
            velocityDpPerSec = 100f,
        )
        assertEquals(2, step.columnDelta)
        assertEquals(0, step.lineDelta)
        assertEquals(2f, step.remainderDxDp, 0.01f)

        val vert = SmartSymbolRailCatalog.computeSwipeCursorDelta(
            accumulatedDxDp = 0f,
            accumulatedDyDp = 56f,
            velocityDpPerSec = 0f,
        )
        assertEquals(2, vert.lineDelta)
    }

    @Test
    fun `built-in analyzer flags unmatched delimiters and ignores strings`() {
        val code = """
            def ok():
                s = "unmatched ) inside string"
                return (1 + 2
        """.trimIndent()
        val diags = BuiltInLanguageServerProvider.analyzeDelimitersAndSyntax(
            fileUriString = "file:///main.py",
            fileName = "main.py",
            language = CodeLanguage.PYTHON,
            text = code,
        )
        assertEquals(1, diags.size)
        assertTrue(diags.first().message.contains("Unclosed '('"))
    }

    @Test
    fun `symbol extractor finds functions and classes`() {
        val py = """
            class Engine:
                def start(self):
                    pass
            async def run_loop():
                pass
        """.trimIndent()
        val symbols = EditorSymbolExtractor.extractSymbols(py, CodeLanguage.PYTHON)
        assertEquals(listOf("Engine", "start", "run_loop"), symbols.map { it.name })
    }
}
