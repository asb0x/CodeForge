package io.codeforge.android.core.aiactions

import io.codeforge.android.core.aiactions.review.AiReviewAndTestUseCase
import io.codeforge.android.core.aiactions.review.StaticReviewAnalyzer
import io.codeforge.android.core.storage.CodeLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewAndTestAnalyzerTest {

    @Test
    fun `static security scanner detects injection, secrets, crypto, and webview issues`() {
        val insecureCode = """
            val apiKey = "sk-proj-hardcodedsecret1234567890"
            val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
            webView.settings.setJavaScriptEnabled(true)
            Runtime.getRuntime().exec(cmd)
        """.trimIndent()

        val findings = StaticReviewAnalyzer.scanCodeForSecurityIssues(insecureCode)
        assertTrue(findings.any { it.category == "Hardcoded Secrets" })
        assertTrue(findings.any { it.category == "Crypto/Storage" })
        assertTrue(findings.any { it.category == "Android Component" })
        assertTrue(findings.any { it.category == "Injection" })

        val md = StaticReviewAnalyzer.formatReportMarkdown("Main.kt", findings, "Looks risky.")
        assertTrue("# Code & Security Review: Main.kt" in md)
        assertTrue("Hardcoded Secrets" in md)
    }

    @Test
    fun `heuristic coverage analyzer computes covered vs uncovered functions with disclaimer`() {
        val source = """
            def add(a, b):
                return a + b

            def multiply(a, b):
                return a * b
        """.trimIndent()
        val tests = """
            import unittest
            class T(unittest.TestCase):
                def test_add(self):
                    self.assertEqual(add(2, 3), 5)
        """.trimIndent()

        val report = StaticReviewAnalyzer.analyzeHeuristicCoverage(
            filePath = "math.py",
            sourceContent = source,
            testContent = tests,
            language = CodeLanguage.PYTHON,
        )
        assertEquals(2, report.totalFunctions)
        assertEquals(listOf("add"), report.coveredFunctions)
        assertEquals(listOf("multiply"), report.uncoveredFunctions)
        assertEquals(50, report.estimatedPercent)
        assertTrue("Heuristic" in report.disclaimer)

        val (testFile, framework) = AiReviewAndTestUseCase.suggestTestFileAndFramework("math.py", CodeLanguage.PYTHON)
        assertEquals("test_math.py", testFile)
        assertTrue("unittest" in framework)
    }
}
