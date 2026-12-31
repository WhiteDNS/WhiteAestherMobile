package com.whitedns.whiteaesther.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticPrivacyTest {
    @Test fun stripsSecretsWhileKeepingEndpointAndCertificateFingerprint() {
        val fingerprint = "ab".repeat(32)
        val line = DiagnosticPrivacy.safeMessage(
            """https://reader:pass@example.net:8443/path?key=hidden vless://secret@example.net """ +
                """{"password":"two words","uuid":"12345678-1234-1234-1234-123456789abc"} """ +
                "Authorization: Bearer secret-token lanPassword=lan-secret client_id: [41, 42, 43] peer_spki_sha256=$fingerprint",
        )
        listOf("reader", "hidden", "two words", "secret-token", "lan-secret", "41, 42, 43", "12345678", "vless://").forEach {
            assertFalse(line.contains(it))
        }
        assertTrue(line.contains("https://example.net:8443"))
        assertTrue(line.contains(fingerprint))
    }

    @Test fun addressAliasesKeepPortsAndDistinguishPeers() {
        val aliases = DiagnosticAddressAliases()
        assertEquals(
            "[ipv4-2]:443 [ipv4-3]:8443 [ipv6-1]:500 [ipv4-2]:8443 [ipv6-1]",
            aliases.redact("192.0.2.1:443 192.0.2.2:8443 [2001:db8::1]:500 192.0.2.1:8443 2001:db8::1"),
        )
    }

    @Test fun nativeEventsRetainSeverityAndTime() {
        EngineLog.clear()
        try {
            EngineLog.recordNative(listOf("1234\tTRACE\tprobe complete"))
            val entry = EngineLog.entries.value.single()
            assertEquals(1234L, entry.timeMillis)
            assertEquals(LogLevel.TRACE, entry.level)
            assertEquals("probe complete", entry.message)
        } finally {
            EngineLog.clear()
        }
    }
}
