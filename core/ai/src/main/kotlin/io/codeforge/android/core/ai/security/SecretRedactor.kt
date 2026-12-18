package io.codeforge.android.core.ai.security

/**
 * Redacts HTTP auth headers, API key query parameters, and inline token patterns from logs and errors.
 */
object SecretRedactor {
    private val sensitiveHeaderNames = setOf(
        "authorization",
        "x-api-key",
        "x-goog-api-key",
        "api-key",
        "x-auth-token",
        "cookie",
        "set-cookie",
        "proxy-authorization",
    )

    private val queryKeyRegex = Regex(
        """([?&](?:key|api_key|apikey|token|access_token|secret|auth)=)([^&\s"']+)""",
        RegexOption.IGNORE_CASE,
    )
    private val bearerRegex = Regex("""(Bearer\s+)[A-Za-z0-9._\-+/=]{8,}""", RegexOption.IGNORE_CASE)
    private val headerLineRegex = Regex(
        """(?im)^(\s*(?:authorization|x-api-key|x-goog-api-key|api-key|x-auth-token)\s*:\s*)(.+)$""",
    )
    private val inlineKeyRegex = Regex(
        """\b(?:sk-ant-[A-Za-z0-9\-_]{12,}|sk-[A-Za-z0-9\-_]{16,}|AIza[0-9A-Za-z\-_]{20,}|ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|AKIA[0-9A-Z]{16}|xox[baprs]-[A-Za-z0-9\-]{12,})\b""",
    )

    fun isSensitiveHeader(name: String): Boolean = name.trim().lowercase() in sensitiveHeaderNames

    fun redactHeaderValue(name: String, value: String): String =
        if (isSensitiveHeader(name)) "[REDACTED]" else redactText(value)

    fun redactUrl(url: String): String = queryKeyRegex.replace(url) { match ->
        "${match.groupValues[1]}[REDACTED]"
    }

    fun redactText(input: String): String {
        if (input.isEmpty()) return input
        var out = redactUrl(input)
        out = headerLineRegex.replace(out) { "${it.groupValues[1]}[REDACTED]" }
        out = bearerRegex.replace(out) { "${it.groupValues[1]}[REDACTED]" }
        out = inlineKeyRegex.replace(out) { "[REDACTED_KEY]" }
        return out
    }
}
