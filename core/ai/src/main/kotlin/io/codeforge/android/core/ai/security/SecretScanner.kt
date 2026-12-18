package io.codeforge.android.core.ai.security

import kotlin.math.ln

data class SecretScanResult(
    val redactedText: String,
    val findingsCount: Int,
    val findingKinds: Set<String>,
)

/**
 * Scans outbound context using signature regexes and Shannon entropy checks to redact credentials
 * before any prompt leaves the device.
 */
object SecretScanner {
    private data class PatternRule(val kind: String, val regex: Regex)

    private val patternRules = listOf(
        PatternRule(
            "PEM_PRIVATE_KEY",
            Regex("""-----BEGIN (?:RSA |EC |DSA |OPENSSH |PGP )?PRIVATE KEY-----[\s\S]*?-----END (?:RSA |EC |DSA |OPENSSH |PGP )?PRIVATE KEY-----"""),
        ),
        PatternRule("OPENAI_KEY", Regex("""\bsk-(?:proj-|svcacct-)?[A-Za-z0-9\-_]{20,}\b""")),
        PatternRule("ANTHROPIC_KEY", Regex("""\bsk-ant-[A-Za-z0-9\-_]{16,}\b""")),
        PatternRule("GOOGLE_API_KEY", Regex("""\bAIza[0-9A-Za-z\-_]{30,}\b""")),
        PatternRule("AWS_ACCESS_KEY", Regex("""\b(?:AKIA|ASIA)[0-9A-Z]{16}\b""")),
        PatternRule("GITHUB_TOKEN", Regex("""\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{20,}\b|\bgithub_pat_[A-Za-z0-9_]{22,}\b""")),
        PatternRule("SLACK_TOKEN", Regex("""\bxox[baprs]-[0-9A-Za-z\-]{12,}\b""")),
        PatternRule("STRIPE_KEY", Regex("""\b(?:sk|rk)_(?:live|test)_[0-9a-zA-Z]{16,}\b""")),
        PatternRule("JWT", Regex("""\beyJ[A-Za-z0-9_-]{8,}\.eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\b""")),
        PatternRule("URL_CREDENTIALS", Regex("""([a-zA-Z][a-zA-Z0-9+.-]*://[^/\s:@]+:)([^/\s@]+)(@)""")),
        PatternRule(
            "ASSIGNED_SECRET",
            Regex(
                """(?i)\b(?:api[_-]?key|secret[_-]?key|access[_-]?token|auth[_-]?token|client[_-]?secret|password|passwd|private[_-]?key|bearer)\b\s*[:=]\s*["']?([A-Za-z0-9._\-+/=]{12,})["']?""",
            ),
        ),
    )

    // Quoted or assigned string candidates for Shannon entropy inspection
    private val entropyCandidateRegex = Regex("""["']([A-Za-z0-9+/_=\-]{20,128})["']""")
    private val placeholderTokens = setOf("REDACTED", "EXAMPLE", "PLACEHOLDER", "CHANGEME", "YOUR_KEY_HERE")

    fun scanAndRedact(input: String): SecretScanResult {
        if (input.isEmpty()) return SecretScanResult(input, 0, emptySet())
        var text = input
        var count = 0
        val kinds = linkedSetOf<String>()

        for (rule in patternRules) {
            text = rule.regex.replace(text) { match ->
                count++
                kinds += rule.kind
                if (rule.kind == "URL_CREDENTIALS" && match.groupValues.size >= 4) {
                    "${match.groupValues[1]}[REDACTED_SECRET:URL_CREDENTIALS]${match.groupValues[3]}"
                } else {
                    "[REDACTED_SECRET:${rule.kind}]"
                }
            }
        }

        text = entropyCandidateRegex.replace(text) { match ->
            val candidate = match.groupValues[1]
            if (shouldRedactHighEntropy(candidate)) {
                count++
                kinds += "HIGH_ENTROPY"
                "\"[REDACTED_SECRET:HIGH_ENTROPY]\""
            } else {
                match.value
            }
        }

        return SecretScanResult(
            redactedText = text,
            findingsCount = count,
            findingKinds = kinds,
        )
    }

    internal fun shannonEntropy(value: String): Double {
        if (value.isEmpty()) return 0.0
        val counts = IntArray(128)
        var total = 0
        for (ch in value) {
            val code = ch.code
            if (code in 0..127) {
                counts[code]++
                total++
            }
        }
        if (total == 0) return 0.0
        var entropy = 0.0
        for (c in counts) {
            if (c > 0) {
                val p = c.toDouble() / total
                entropy -= p * (ln(p) / ln(2.0))
            }
        }
        return entropy
    }

    private fun shouldRedactHighEntropy(candidate: String): Boolean {
        if (candidate.startsWith("REDACTED_SECRET")) return false
        val upper = candidate.uppercase()
        if (placeholderTokens.any { it in upper }) return false
        // Ignore obvious file paths or identifiers without digits/mixed classes
        if ('/' in candidate && candidate.count { it == '/' } >= 2 && '=' !in candidate && '+' !in candidate) {
            return false
        }
        val hasLower = candidate.any { it in 'a'..'z' }
        val hasUpper = candidate.any { it in 'A'..'Z' }
        val hasDigit = candidate.any { it in '0'..'9' }
        val classCount = listOf(hasLower, hasUpper, hasDigit).count { it }
        if (classCount < 2) return false
        return shannonEntropy(candidate) >= 3.7
    }
}
