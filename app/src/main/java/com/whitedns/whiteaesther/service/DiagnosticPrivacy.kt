package com.whitedns.whiteaesther.service

import java.net.InetAddress
import java.net.URI
import java.util.Locale

internal object DiagnosticPrivacy {
    private val uri = Regex("""(?i)\b[a-z][a-z0-9+.-]*://[^\s"'<>]+""")
    private val uuid = Regex("""(?i)\b[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\b""")
    private val pem = Regex("""-----BEGIN [^-]*(?:PRIVATE KEY|CERTIFICATE)-----""")
    private val credentials = Regex(
        """(?i)(\b(?:(?:lan|proxy|server|client|shared|access|refresh|auth)[-_ ]?)?(?:password|passwd|username|secret|private[-_ ]?key|token|uuid|device[-_ ]?id|client[-_ ]?id|credentials?|api[-_ ]?key|authorization|cookie|set-cookie)["']?\s*[:=]\s*)(?:"(?:\\.|[^"\\])*(?:"|$)|'(?:\\.|[^'\\])*(?:'|$)|\[[^\]\r\n]*]?|(?:Bearer\s+|Basic\s+)?[^\s,;}]+)""",
    )

    fun safeMessage(message: String): String {
        if (message.contains(pem)) {
            return "[key or certificate body omitted]"
        }
        val withoutCredentials = credentials.replace(message) { it.groupValues[1] + "[redacted]" }
        return uuid.replace(uri.replace(withoutCredentials) { match ->
            val value = runCatching { URI(match.value.trimEnd('.', ',', ';', ')')) }.getOrNull()
            if (value == null || value.host == null || !value.scheme.equals("https", true) &&
                !value.scheme.equals("http", true)
            ) {
                "[link redacted]"
            } else {
                val port = if (value.port >= 0) ":" + value.port else ""
                value.scheme + "://" + value.host + port
            }
        }, "[id]")
    }
}

/** Keeps address equality and ports visible without publishing the addresses. */
internal class DiagnosticAddressAliases {
    private val aliases = mutableMapOf<String, String>()

    fun redact(message: String): String {
        val ipv6Masked = IPV6.replace(message) { match ->
            val ip = match.value.removeSurrounding("[", "]").substringBefore('%')
            if (':' !in ip) return@replace match.value
            val address = runCatching { InetAddress.getByName(ip) }.getOrNull()
            if (address == null) match.value else alias(address.hostAddress ?: ip, "ipv6")
        }
        return IPV4.replace(ipv6Masked) { match ->
            if (match.value.split('.').any { it.toInt() > 255 }) match.value
            else alias(match.value, "ipv4")
        }
    }

    private fun alias(address: String, family: String): String =
        aliases.getOrPut(address.lowercase(Locale.ROOT)) { "[$family-" + (aliases.size + 1) + "]" }

    private companion object {
        val IPV4 = Regex("""(?<![\w.])(?:\d{1,3}\.){3}\d{1,3}(?![\w.])""")
        val IPV6 = Regex("""(?i)\[[0-9a-f:.]+(?:%[\w.-]+)?]|(?<![\w:.])(?:[0-9a-f]{0,4}:){2,}[0-9a-f:.]*(?:%[\w.-]+)?(?![\w:])""")
    }
}
