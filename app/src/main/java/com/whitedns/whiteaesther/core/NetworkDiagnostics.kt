package com.whitedns.whiteaesther.core

import android.content.Context
import com.whitedns.whiteaesther.R
import com.whitedns.whiteaesther.data.NetworkPreFlightHint
import com.whitedns.whiteaesther.service.NetworkIdentity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class DiagRegion(val wireName: String, val rawRes: Int) {
    IR("ir", R.raw.filternet_region_ir),
    GLOBAL("global", R.raw.filternet_region_global),
}

data class NetworkDiagSummary(
    val rootCauseVerdict: String = "",
    val healthScore: Int = 0,
    val censorshipSeverity: String = "",
    val dnsSpoofed: Boolean = false,
    val httpsRrStripped: Boolean = false,
    val dotBlocked: Boolean = false,
    val quicBlocked: Boolean = false,
    val domainDohBlocked: Boolean = false,
    val bareIpDohWorks: Boolean = false,
    val sniResetConfirmed: Boolean = false,
    val antiFragTrapDetected: Boolean = false,
    val inlineHttp302Injected: Boolean = false,
    val altPortsBlocked: Boolean = false,
    val bestEvasionMethod: String = "",
    val recommendedFragment: String = "",
    val recommendedDns: String = "",
    val workingEvasions: List<String> = emptyList(),
    val workingBareIpDoh: List<String> = emptyList(),
    val cleanTcp53Servers: List<String> = emptyList(),
    val headlineFa: String = "",
    val headlineEn: String = "",
    val findingsFa: List<String> = emptyList(),
    val findingsEn: List<String> = emptyList(),
    val domesticMbps: Double = 0.0,
    val internationalMbps: Double = 0.0,
    val domesticPingMs: Double = 0.0,
    val foreignPingMs: Double = 0.0,
    val localGatewayLossPct: Double = 0.0,
) {
    fun suggestedEchDns(): String? = when {
        workingBareIpDoh.isNotEmpty() -> workingBareIpDoh.first()
        cleanTcp53Servers.isNotEmpty() -> "tcp://${cleanTcp53Servers.first()}:53"
        recommendedDns.startsWith("https://") -> recommendedDns
        else -> null
    }

    fun suggestsHeaderSplit(): Boolean =
        antiFragTrapDetected ||
            bestEvasionMethod == "tls_header_micro_split" ||
            workingEvasions.any { it == "rec_hdr_split" || it == "split_5b" }

    fun suggestsRecordSplit(): Boolean =
        !suggestsHeaderSplit() && (
            bestEvasionMethod == "tls_record_fragment" ||
                workingEvasions.any { it == "rec_split_2" || it == "rec_split_5" }
            )

    fun formatForReport(isPersian: Boolean): String = buildString {
        appendLine("--- network diagnostics ---")
        appendLine("verdict=$rootCauseVerdict score=$healthScore/100 severity=$censorshipSeverity")
        appendLine(
            "dnsSpoofed=$dnsSpoofed httpsRrStripped=$httpsRrStripped dotBlocked=$dotBlocked " +
                "quicBlocked=$quicBlocked bareIpDoh=$bareIpDohWorks sniReset=$sniResetConfirmed " +
                "antiFragTrap=$antiFragTrapDetected inline302=$inlineHttp302Injected altPortsBlocked=$altPortsBlocked",
        )
        if (bestEvasionMethod.isNotBlank()) appendLine("bestEvasion=$bestEvasionMethod fragment=$recommendedFragment")
        if (workingEvasions.isNotEmpty()) appendLine("workingEvasions=${workingEvasions.joinToString(",")}")
        if (recommendedDns.isNotBlank()) appendLine("recommendedDns=$recommendedDns")
        if (domesticMbps > 0 || internationalMbps > 0) {
            appendLine("speed domestic=${"%.2f".format(domesticMbps)}Mbps(${"%.1f".format(domesticPingMs)}ms) international=${"%.2f".format(internationalMbps)}Mbps(${"%.1f".format(foreignPingMs)}ms)")
        }
        val headline = if (isPersian) headlineFa.ifBlank { headlineEn } else headlineEn.ifBlank { headlineFa }
        if (headline.isNotBlank()) appendLine("headline=$headline")
    }.trimEnd()
}

data class NetworkDiagSnapshot(
    val runId: Long = 0L,
    val running: Boolean = false,
    val done: Boolean = false,
    val stage: String = "",
    val percent: Int = 0,
    val detail: String = "",
    val error: String? = null,
    val htmlPath: String? = null,
    val summary: NetworkDiagSummary? = null,
)

/**
 * Thin Kotlin client over the FilterNet Go package compiled inside
 * `libwhiteaestherchain.so`. Degrades cleanly when the optional chain library
 * is absent from a build.
 */
object NetworkDiagnostics {
    fun isAvailable(): Boolean = NativeChainBridge.isAvailable

    fun reportsDir(context: Context): File =
        File(context.cacheDir, "reports").apply { mkdirs() }

    fun runPreFlight(
        context: Context,
        useSocketProtector: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ): Result<NetworkPreFlightHint> {
        if (!isAvailable()) {
            return Result.failure(IllegalStateException("Network diagnostics library unavailable"))
        }
        val link = NetworkIdentity.underlyingLinkInfo(context)
        val args = JSONObject()
            .put("localDns", link.firstIpv4Dns())
            .put("localGateway", link.ipv4Gateway())
            .put("useSocketProtector", useSocketProtector)
        val reply = NativeChainBridge.invoke("runNetworkPreFlight", args)
        if (!reply.ok) return Result.failure(IllegalStateException(reply.error ?: "pre-flight failed"))
        val obj = reply.data as? JSONObject
            ?: return Result.failure(IllegalStateException("invalid pre-flight response"))
        return Result.success(parsePreFlightJson(obj, nowMs))
    }

    fun startFullDiag(
        context: Context,
        region: DiagRegion,
        quick: Boolean,
        skipSpeedtest: Boolean,
        redactIp: Boolean,
        lang: String,
        useSocketProtector: Boolean = false,
    ): Result<Long> {
        if (!isAvailable()) {
            return Result.failure(IllegalStateException("Network diagnostics library unavailable"))
        }
        val link = NetworkIdentity.underlyingLinkInfo(context)
        val regionJson = runCatching {
            context.resources.openRawResource(region.rawRes).bufferedReader().use { it.readText() }
        }.getOrDefault("")
        val htmlFile = File(reportsDir(context), "filternet-report.html")
        val args = JSONObject()
            .put("region", region.wireName)
            .put("regionConfigJson", regionJson)
            .put("lang", if (lang == "fa") "fa" else "en")
            .put("outputHtmlPath", htmlFile.absolutePath)
            .put("cacheDir", reportsDir(context).absolutePath)
            .put("localDns", link.firstIpv4Dns())
            .put("localGateway", link.ipv4Gateway())
            .put("redactIp", redactIp)
            .put("quick", quick)
            .put("skipSpeedtest", skipSpeedtest)
            .put("useSocketProtector", useSocketProtector)
        val reply = NativeChainBridge.invoke("startNetworkDiag", args)
        if (!reply.ok) return Result.failure(IllegalStateException(reply.error ?: "could not start diagnostics"))
        val runId = (reply.data as? JSONObject)?.optLong("runId", 0L) ?: 0L
        return Result.success(runId)
    }

    fun pollDiag(): Result<NetworkDiagSnapshot> {
        if (!isAvailable()) {
            return Result.failure(IllegalStateException("Network diagnostics library unavailable"))
        }
        val reply = NativeChainBridge.invoke("pollNetworkDiag")
        if (!reply.ok) return Result.failure(IllegalStateException(reply.error ?: "poll failed"))
        val obj = reply.data as? JSONObject
            ?: return Result.failure(IllegalStateException("invalid poll response"))
        return Result.success(parseSnapshotJson(obj))
    }

    fun cancelDiag() {
        if (isAvailable()) {
            runCatching { NativeChainBridge.invoke("cancelNetworkDiag") }
        }
    }

    internal fun parsePreFlightJson(obj: JSONObject, nowMs: Long): NetworkPreFlightHint =
        NetworkPreFlightHint.fromJson(obj).copy(atMs = nowMs)

    internal fun parseSnapshotJson(obj: JSONObject): NetworkDiagSnapshot {
        val summaryObj = obj.optJSONObject("summary")
        val reportObj = obj.optString("reportJson").takeIf { it.isNotBlank() }?.let {
            runCatching { JSONObject(it) }.getOrNull()
        }
        val speed = reportObj?.optJSONObject("speedtest")
        val summary = summaryObj?.let { s ->
            NetworkDiagSummary(
                rootCauseVerdict = s.optString("root_cause_verdict"),
                healthScore = s.optInt("health_score"),
                censorshipSeverity = s.optString("censorship_severity"),
                dnsSpoofed = s.optBoolean("dns_spoofed"),
                httpsRrStripped = s.optBoolean("https_rr_stripped"),
                dotBlocked = s.optBoolean("dot_blocked"),
                quicBlocked = s.optBoolean("quic_blocked"),
                domainDohBlocked = s.optBoolean("domain_doh_blocked"),
                bareIpDohWorks = s.optBoolean("bare_ip_doh_works"),
                sniResetConfirmed = s.optBoolean("sni_reset_confirmed"),
                antiFragTrapDetected = s.optBoolean("anti_frag_trap_detected"),
                inlineHttp302Injected = s.optBoolean("inline_http302_injected"),
                altPortsBlocked = s.optBoolean("alt_ports_blocked"),
                bestEvasionMethod = s.optString("best_evasion_method"),
                recommendedFragment = s.optString("recommended_fragment"),
                recommendedDns = s.optString("recommended_dns"),
                workingEvasions = s.optJSONArray("working_evasions").toStringList(),
                workingBareIpDoh = s.optJSONArray("working_bare_ip_doh").toStringList(),
                cleanTcp53Servers = s.optJSONArray("clean_tcp53_servers").toStringList(),
                headlineFa = s.optString("headline_fa"),
                headlineEn = s.optString("headline_en"),
                findingsFa = s.optJSONArray("findings_fa").toStringList(),
                findingsEn = s.optJSONArray("findings_en").toStringList(),
                domesticMbps = speed?.optJSONObject("domestic")?.optDouble("download_mbps", 0.0) ?: 0.0,
                internationalMbps = speed?.optJSONObject("international")?.optDouble("download_mbps", 0.0) ?: 0.0,
                domesticPingMs = speed?.optJSONObject("domestic_tier")?.optDouble("median_ms", 0.0) ?: 0.0,
                foreignPingMs = speed?.optJSONObject("foreign_tier")?.optDouble("median_ms", 0.0) ?: 0.0,
                localGatewayLossPct = speed?.optJSONObject("local_gateway")?.optDouble("loss_pct", 0.0) ?: 0.0,
            )
        }
        return NetworkDiagSnapshot(
            runId = obj.optLong("runId"),
            running = obj.optBoolean("running"),
            done = obj.optBoolean("done"),
            stage = obj.optString("stage"),
            percent = obj.optInt("percent"),
            detail = obj.optString("detail"),
            error = obj.optString("error").takeIf { it.isNotBlank() },
            htmlPath = obj.optString("htmlPath").takeIf { it.isNotBlank() },
            summary = summary,
        )
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return buildList {
            for (i in 0 until length()) {
                val value = optString(i).trim()
                if (value.isNotEmpty()) add(value)
            }
        }
    }
}
