package io.codeforge.android.core.ai.security

import kotlinx.serialization.Serializable

@Serializable
data class ProjectPrivacyRules(
    val extraDenyPatterns: List<String> = emptyList(),
    val explicitAllowPatterns: List<String> = emptyList(),
)

data class FileFilterDecision(
    val allowed: Boolean,
    val reason: String,
    val isDefaultSensitive: Boolean,
)

/**
 * Enforces default-deny exclusions for secrets, keystores, `.git/`, sensitive `.gitignore` rules,
 * and per-project allow/deny overrides before indexing or sending context to AI providers.
 */
object SensitiveFileFilter {
    private val hardDeniedNames = setOf(
        "local.properties",
        "google-services.json",
        "googleservice-info.plist",
    )

    private val hardDeniedExtensions = setOf(
        "jks", "keystore", "pem", "key", "p12", "pfx", "kdbx", "pkcs12", "der", "crt",
    )

    private val hardDeniedPrefixes = listOf(
        ".env",
        "id_rsa",
        "id_ed25519",
        "id_ecdsa",
        "id_dsa",
        "secrets",
    )

    private val sensitiveGitignoreKeywords = listOf(
        "secret", "key", "token", "cred", "env", "cert", "password", "passwd", "private", "keystore",
    )

    fun evaluate(
        relativePath: String,
        gitignorePatterns: List<String> = emptyList(),
        projectRules: ProjectPrivacyRules = ProjectPrivacyRules(),
    ): FileFilterDecision {
        val normalized = relativePath.replace('\\', '/').trimStart('/')
        if (normalized.isEmpty()) {
            return FileFilterDecision(allowed = false, reason = "Empty path", isDefaultSensitive = true)
        }
        val segments = normalized.split('/').filter { it.isNotEmpty() }
        val fileName = segments.lastOrNull().orEmpty()
        val fileNameLower = fileName.lowercase()

        // Never allow .git internals or keystores regardless of user overrides
        if (segments.any { it == ".git" }) {
            return FileFilterDecision(allowed = false, reason = ".git directory is always excluded", isDefaultSensitive = true)
        }

        val isExplicitlyAllowed = projectRules.explicitAllowPatterns.any { matchesGlob(normalized, fileName, it) }

        if (projectRules.extraDenyPatterns.any { matchesGlob(normalized, fileName, it) }) {
            return FileFilterDecision(allowed = false, reason = "Denied by project privacy rule", isDefaultSensitive = false)
        }

        val defaultSensitiveReason = detectDefaultSensitive(normalized, fileNameLower)
        if (defaultSensitiveReason != null) {
            return if (isExplicitlyAllowed) {
                FileFilterDecision(allowed = true, reason = "Explicitly allowed by project override", isDefaultSensitive = true)
            } else {
                FileFilterDecision(allowed = false, reason = defaultSensitiveReason, isDefaultSensitive = true)
            }
        }

        val sensitiveIgnorePattern = gitignorePatterns.firstOrNull { pattern ->
            isSensitiveIgnorePattern(pattern) && matchesGlob(normalized, fileName, pattern)
        }
        if (sensitiveIgnorePattern != null) {
            return if (isExplicitlyAllowed) {
                FileFilterDecision(allowed = true, reason = "Explicitly allowed over sensitive .gitignore rule", isDefaultSensitive = true)
            } else {
                FileFilterDecision(
                    allowed = false,
                    reason = "Excluded by sensitive .gitignore rule ($sensitiveIgnorePattern)",
                    isDefaultSensitive = true,
                )
            }
        }

        return FileFilterDecision(allowed = true, reason = "Allowed", isDefaultSensitive = false)
    }

    fun parseGitignore(content: String): List<String> = content.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("!") }
        .toList()

    private fun detectDefaultSensitive(normalizedPath: String, fileNameLower: String): String? {
        if (fileNameLower in hardDeniedNames) {
            return "Default-denied sensitive file ($fileNameLower)"
        }
        val ext = fileNameLower.substringAfterLast('.', "")
        if (ext in hardDeniedExtensions) {
            return "Default-denied key/certificate extension (.$ext)"
        }
        if (hardDeniedPrefixes.any { prefix -> fileNameLower == prefix || fileNameLower.startsWith("$prefix.") || fileNameLower.startsWith("${prefix}_") || fileNameLower.startsWith("${prefix}-") }) {
            return "Default-denied secret file pattern ($fileNameLower)"
        }
        if ("secret" in fileNameLower || "credential" in fileNameLower) {
            return "Default-denied credential/secret filename ($fileNameLower)"
        }
        if (normalizedPath.lowercase().split('/').any { it == "secrets" || it == ".secrets" }) {
            return "Default-denied secrets directory"
        }
        return null
    }

    private fun isSensitiveIgnorePattern(pattern: String): Boolean {
        val lower = pattern.lowercase()
        return sensitiveGitignoreKeywords.any { it in lower }
    }

    private fun matchesGlob(path: String, fileName: String, rawPattern: String): Boolean {
        val pattern = rawPattern.trim().removePrefix("./").trimEnd('/')
        if (pattern.isEmpty()) return false
        val target = if ('/' in pattern) path else fileName
        val regex = globToRegex(pattern)
        return regex.matches(target) || (('/' in pattern) && regex.matches(path))
    }

    private fun globToRegex(glob: String): Regex {
        val sb = StringBuilder("^")
        var i = 0
        while (i < glob.length) {
            val c = glob[i]
            when {
                c == '*' && i + 1 < glob.length && glob[i + 1] == '*' -> {
                    sb.append(".*")
                    i += 2
                    if (i < glob.length && glob[i] == '/') i++
                }
                c == '*' -> {
                    sb.append("[^/]*")
                    i++
                }
                c == '?' -> {
                    sb.append("[^/]")
                    i++
                }
                c in ".+^$()[]{}|\\" -> {
                    sb.append('\\').append(c)
                    i++
                }
                else -> {
                    sb.append(c)
                    i++
                }
            }
        }
        sb.append('$')
        return Regex(sb.toString(), RegexOption.IGNORE_CASE)
    }
}
