package com.whitedns.whiteaesther.ui

import com.whitedns.whiteaesther.core.NetworkDiagSummary
import com.whitedns.whiteaesther.data.AppSettings
import org.junit.Assert.*
import org.junit.Test

class DiagnosticsReportTest {
    @Test
    fun buildReportIncludesRedactedNetworkDiagSummaryWhenRequested() {
        val summary = NetworkDiagSummary(
            rootCauseVerdict = "ISP_CORE_FILTERING_CONFIRMED",
            healthScore = 20,
            censorshipSeverity = "EXTREME",
            dnsSpoofed = true,
            quicBlocked = true,
            antiFragTrapDetected = true,
            bestEvasionMethod = "tls_header_micro_split",
            recommendedFragment = "tlshello,1-5,5-15",
            recommendedDns = "https://9.9.9.9/dns-query",
            workingBareIpDoh = listOf("https://9.9.9.9/dns-query"),
            headlineEn = "Filtering confirmed on 198.51.100.7",
        )
        val redacted = buildReport(
            settings = AppSettings(),
            nativeVersion = "test",
            entries = emptyList(),
            includeDevice = false,
            includeEvents = false,
            includeSettings = false,
            redact = true,
            networkDiag = summary,
            isPersian = false,
        )
        assertTrue(redacted.contains("--- network diagnostics ---"))
        assertTrue(redacted.contains("verdict=ISP_CORE_FILTERING_CONFIRMED"))
        assertFalse(redacted.contains("198.51.100.7"))
        assertTrue(redacted.contains("0.0.0.0:port"))

        val unredacted = buildReport(
            settings = AppSettings(),
            nativeVersion = "test",
            entries = emptyList(),
            includeDevice = false,
            includeEvents = false,
            includeSettings = false,
            redact = false,
            networkDiag = summary,
            isPersian = false,
        )
        assertTrue(unredacted.contains("198.51.100.7"))
    }
}
