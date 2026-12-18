package io.codeforge.android.core.ai.security

import io.codeforge.android.core.ai.model.AiProviderMode
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.InetAddress

sealed interface EndpointValidation {
    data class Allowed(
        val normalizedUrl: String,
        val isCleartextLocal: Boolean,
        val warningMessage: String? = null,
    ) : EndpointValidation

    data class Rejected(val reason: String) : EndpointValidation
}

/**
 * Enforces HTTPS for all cloud/public endpoints and permits cleartext HTTP strictly for explicit
 * user-configured loopback/LAN endpoints in LOCAL_NETWORK mode with a visible warning.
 */
object EndpointSecurityPolicy {
    fun validate(rawEndpoint: String, mode: AiProviderMode): EndpointValidation {
        if (mode == AiProviderMode.ON_DEVICE) {
            return EndpointValidation.Allowed(normalizedUrl = "", isCleartextLocal = false)
        }
        val trimmed = rawEndpoint.trim().trimEnd('/')
        if (trimmed.isEmpty()) {
            return EndpointValidation.Rejected("Endpoint URL cannot be empty")
        }
        val parsed = trimmed.toHttpUrlOrNull()
            ?: return EndpointValidation.Rejected("Invalid HTTP/HTTPS endpoint URL")

        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            return EndpointValidation.Rejected("Embedded credentials in endpoint URL are not permitted")
        }

        val host = parsed.host.lowercase()
        val isHttps = parsed.isHttps

        if (mode == AiProviderMode.CLOUD) {
            if (!isHttps) {
                return EndpointValidation.Rejected("Cloud providers require HTTPS (cleartext HTTP is blocked)")
            }
            return EndpointValidation.Allowed(
                normalizedUrl = parsed.toString().trimEnd('/'),
                isCleartextLocal = false,
            )
        }

        // LOCAL_NETWORK mode
        val isLocal = isLoopbackOrPrivateLanHost(host)
        if (!isHttps) {
            if (!isLocal) {
                return EndpointValidation.Rejected(
                    "Cleartext HTTP is permitted only for loopback or private LAN addresses; use HTTPS for '$host'",
                )
            }
            return EndpointValidation.Allowed(
                normalizedUrl = parsed.toString().trimEnd('/'),
                isCleartextLocal = true,
                warningMessage = "Cleartext HTTP to local endpoint '$host'. Traffic on your local network is unencrypted.",
            )
        }

        return EndpointValidation.Allowed(
            normalizedUrl = parsed.toString().trimEnd('/'),
            isCleartextLocal = false,
        )
    }

    internal fun isLoopbackOrPrivateLanHost(host: String): Boolean {
        val clean = host.trim().lowercase().removeSurrounding("[", "]")
        if (clean == "localhost" || clean == "127.0.0.1" || clean == "::1" || clean == "10.0.2.2" || clean.endsWith(".local")) {
            return true
        }
        val ipv4 = parseIpv4Octets(clean)
        if (ipv4 != null) {
            val (a, b, _, _) = ipv4
            return a == 127 ||
                a == 10 ||
                (a == 172 && b in 16..31) ||
                (a == 192 && b == 168) ||
                (a == 169 && b == 254)
        }
        // Check literal IPv6 loopback/ULA without doing DNS lookups
        if (':' in clean) {
            val addr = runCatching { InetAddress.getByName(clean) }.getOrNull()
            if (addr != null) {
                return addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress
            }
        }
        return false
    }

    private fun parseIpv4Octets(host: String): List<Int>? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val nums = parts.map { it.toIntOrNull() ?: return null }
        if (nums.any { it !in 0..255 }) return null
        return nums
    }
}
