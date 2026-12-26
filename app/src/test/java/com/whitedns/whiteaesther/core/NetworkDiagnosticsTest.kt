package com.whitedns.whiteaesther.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NetworkDiagnosticsTest {
    @Test
    fun parsesPreFlightJsonFromGoEngine() {
        val raw = JSONObject()
            .put("ok", true)
            .put("quic_blocked", true)
            .put("dns_spoofed", true)
            .put("https_rr_stripped", true)
            .put("sni_reset_confirmed", true)
            .put("anti_frag_trap_detected", true)
            .put("working_evasions", JSONArray(listOf("rec_hdr_split", "split_5b")))
            .put("best_evasion_method", "tls_header_micro_split")
            .put("recommended_ech_dns", "https://9.9.9.9/dns-query")
        val hint = NetworkDiagnostics.parsePreFlightJson(raw, 1234L)
        assertTrue(hint.quicBlocked)
        assertTrue(hint.antiFragTrap)
        assertTrue(hint.sniResetConfirmed)
        assertEquals(listOf("rec_hdr_split", "split_5b"), hint.workingEvasions)
        assertEquals("https://9.9.9.9/dns-query", hint.bestEchDns)
        assertEquals(1234L, hint.atMs)
    }

    @Test
    fun parsesPollSnapshotWithSummaryAndSpeedtest() {
        val reportJson = JSONObject().put(
            "speedtest",
            JSONObject()
                .put("domestic", JSONObject().put("download_mbps", 28.4))
                .put("international", JSONObject().put("download_mbps", 6.2))
                .put("domestic_tier", JSONObject().put("median_ms", 21.5))
                .put("foreign_tier", JSONObject().put("median_ms", 142.0))
                .put("local_gateway", JSONObject().put("loss_pct", 0.0)),
        ).toString()
        val summary = JSONObject()
            .put("root_cause_verdict", "ISP_CORE_FILTERING_CONFIRMED")
            .put("health_score", 24)
            .put("censorship_severity", "EXTREME")
            .put("quic_blocked", true)
            .put("anti_frag_trap_detected", true)
            .put("best_evasion_method", "tls_header_micro_split")
            .put("recommended_fragment", "tlshello,1-5,5-15")
            .put("working_evasions", JSONArray(listOf("rec_hdr_split")))
            .put("working_bare_ip_doh", JSONArray(listOf("https://9.9.9.9/dns-query")))
            .put("headline_fa", "فیلترینگ فعال تایید شد")
            .put("headline_en", "Active ISP filtering confirmed")
            .put("findings_fa", JSONArray(listOf("QUIC مسدود است")))
            .put("findings_en", JSONArray(listOf("QUIC is blocked")))
        val snap = NetworkDiagnostics.parseSnapshotJson(
            JSONObject()
                .put("runId", 7L)
                .put("running", false)
                .put("done", true)
                .put("stage", "done")
                .put("percent", 100)
                .put("htmlPath", "/cache/reports/filternet-report.html")
                .put("summary", summary)
                .put("reportJson", reportJson),
        )
        assertTrue(snap.done)
        assertEquals(7L, snap.runId)
        assertEquals(100, snap.percent)
        val s = snap.summary!!
        assertEquals(24, s.healthScore)
        assertTrue(s.suggestsHeaderSplit())
        assertFalse(s.suggestsRecordSplit())
        assertEquals("https://9.9.9.9/dns-query", s.suggestedEchDns())
        assertEquals(28.4, s.domesticMbps, 0.01)
        assertEquals(6.2, s.internationalMbps, 0.01)
        assertTrue(s.formatForReport(false).contains("verdict=ISP_CORE_FILTERING_CONFIRMED"))
    }
}
