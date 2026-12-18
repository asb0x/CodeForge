package io.codeforge.android.core.aiactions.review

import io.codeforge.android.core.ai.security.SecretScanner
import io.codeforge.android.core.context.chunker.CodeChunker
import io.codeforge.android.core.context.model.ChunkKind
import io.codeforge.android.core.storage.CodeLanguage

data class StaticReviewFinding(
    val category: String,
    val severity: String,
    val line: Int?,
    val message: String,
)

data class HeuristicCoverageReport(
    val totalFunctions: Int,
    val coveredFunctions: List<String>,
    val uncoveredFunctions: List<String>,
    val estimatedPercent: Int,
    val disclaimer: String = "Heuristic estimate only (symbol & assertion matching; not runtime line/branch instrumentation).",
)

/**
 * Deterministic static security & quality pre-scan plus heuristic test-coverage analyzer.
 */
object StaticReviewAnalyzer {
    private data class SecurityRule(
        val category: String,
        val severity: String,
        val regex: Regex,
        val message: String,
    )

    private val securityRules = listOf(
        SecurityRule("Injection", "HIGH", Regex("""(?i)(?:Runtime\.getRuntime\(\)\.exec|ProcessBuilder|os\.system|subprocess\.(?:run|Popen)\([^)]*shell\s*=\s*True|eval\(|exec\()"""), "Potential command/code injection sink; prefer argument arrays and avoid shell=True/eval."),
        SecurityRule("Injection", "HIGH", Regex("""(?i)(?:SELECT|INSERT|UPDATE|DELETE)\s+[^"\n]*\$\{|\brawQuery\s*\([^)]*\+"""), "Potential SQL injection via string interpolation/concatenation; use parameterized queries."),
        SecurityRule("Crypto/Storage", "HIGH", Regex("""(?i)(?:AES/ECB|DES|MD5|SHA-1|MODE_WORLD_READABLE|MODE_WORLD_WRITEABLE|TrustAll|X509TrustManager|HostnameVerifier\s*\{)"""), "Insecure cryptography, world-readable storage, or TLS verification bypass detected."),
        SecurityRule("Android Component", "MEDIUM", Regex("""(?i)(?:setJavaScriptEnabled\s*\(\s*true\s*\)|setAllowFileAccess\s*\(\s*true\s*\)|android:exported\s*=\s*"true")"""), "Potentially unsafe WebView or exported Android component configuration; verify origin/permission checks."),
        SecurityRule("Intent/Redirect", "MEDIUM", Regex("""(?i)(?:getIntent\(\)\.get|startActivity\s*\(\s*Intent\.parseUri)"""), "Untrusted Intent data or parseUri usage; validate scheme/component before acting."),
    )

    fun scanCodeForSecurityIssues(content: String): List<StaticReviewFinding> {
        val findings = mutableListOf<StaticReviewFinding>()
        val secretResult = SecretScanner.scanAndRedact(content)
        if (secretResult.findingsCount > 0) {
            findings += StaticReviewFinding(
                category = "Hardcoded Secrets",
                severity = "HIGH",
                line = null,
                message = "Detected ${secretResult.findingsCount} potential secret(s): ${secretResult.findingKinds.joinToString(", ")}.",
            )
        }
        content.lines().forEachIndexed { idx, line ->
            for (rule in securityRules) {
                if (rule.regex.containsMatchIn(line)) {
                    findings += StaticReviewFinding(
                        category = rule.category,
                        severity = rule.severity,
                        line = idx + 1,
                        message = rule.message,
                    )
                }
            }
        }
        return findings
    }

    fun analyzeHeuristicCoverage(
        filePath: String,
        sourceContent: String,
        testContent: String,
        language: CodeLanguage = CodeLanguage.detect(filePath),
    ): HeuristicCoverageReport {
        val chunks = CodeChunker.chunkFile("cov", filePath, "", sourceContent, language)
        val functions = chunks
            .filter { it.kind == ChunkKind.FUNCTION && !it.symbolName.isNullOrBlank() }
            .mapNotNull { it.symbolName }
            .distinct()

        if (functions.isEmpty()) {
            return HeuristicCoverageReport(
                totalFunctions = 0,
                coveredFunctions = emptyList(),
                uncoveredFunctions = emptyList(),
                estimatedPercent = if (testContent.isNotBlank()) 100 else 0,
            )
        }

        val covered = functions.filter { fn ->
            Regex("""\b${Regex.escape(fn)}\b""").containsMatchIn(testContent)
        }
        val uncovered = functions.filterNot { it in covered }
        val pct = ((covered.size.toDouble() / functions.size.toDouble()) * 100.0).toInt().coerceIn(0, 100)

        return HeuristicCoverageReport(
            totalFunctions = functions.size,
            coveredFunctions = covered,
            uncoveredFunctions = uncovered,
            estimatedPercent = pct,
        )
    }

    fun formatReportMarkdown(
        targetLabel: String,
        staticFindings: List<StaticReviewFinding>,
        aiMarkdownBody: String,
    ): String = buildString {
        append("# Code & Security Review: ").append(targetLabel).append("\n\n")
        append("## Automated Static Pre-Checks\n")
        if (staticFindings.isEmpty()) {
            append("- No static security red flags matched local regex/entropy heuristics.\n")
        } else {
            for (f in staticFindings) {
                val loc = f.line?.let { " (line $it)" } ?: ""
                append("- **[${f.severity}] ${f.category}**$loc: ${f.message}\n")
            }
        }
        append("\n## AI Engineering Review\n")
        append(aiMarkdownBody.ifBlank { "_No AI response received._" })
    }
}
