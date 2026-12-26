package com.whitedns.whiteaesther.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Compact pre-flight fingerprint of the underlying ISP network, produced by the
 * embedded FilterNet Go probe before an automatic connect on an unproven or
 * failing network. Used only to reorder [AutoPlanner.aetherLane] and supply a
 * working ECH resolver; never removes any route.
 */
data class NetworkPreFlightHint(
    val quicBlocked: Boolean = false,
    val dnsSpoofed: Boolean = false,
    val httpsRrStripped: Boolean = false,
    val sniResetConfirmed: Boolean = false,
    val antiFragTrap: Boolean = false,
    val workingEvasions: List<String> = emptyList(),
    val bestEvasionMethod: String = "",
    val bestEchDns: String? = null,
    val atMs: Long = 0L,
) {
    fun hasSignal(): Boolean =
        quicBlocked || dnsSpoofed || httpsRrStripped || sniResetConfirmed || antiFragTrap ||
            workingEvasions.isNotEmpty() || !bestEchDns.isNullOrBlank()

    fun summaryText(): String = buildList {
        if (quicBlocked) add("quic=blocked")
        if (antiFragTrap) add("antifrag=trap")
        else if (sniResetConfirmed) add("sni=rst")
        if (dnsSpoofed) add("dns=spoofed")
        if (httpsRrStripped) add("https_rr=stripped")
        if (workingEvasions.isNotEmpty()) add("evasions=${workingEvasions.joinToString(",")}")
        if (!bestEchDns.isNullOrBlank()) add("echDns=$bestEchDns")
    }.joinToString(" ").ifBlank { "clean" }

    fun toJson(): JSONObject = JSONObject()
        .put("quicBlocked", quicBlocked)
        .put("dnsSpoofed", dnsSpoofed)
        .put("httpsRrStripped", httpsRrStripped)
        .put("sniResetConfirmed", sniResetConfirmed)
        .put("antiFragTrap", antiFragTrap)
        .put("workingEvasions", JSONArray(workingEvasions))
        .put("bestEvasionMethod", bestEvasionMethod)
        .put("bestEchDns", bestEchDns.orEmpty())
        .put("at", atMs)

    companion object {
        fun fromJson(json: JSONObject): NetworkPreFlightHint {
            val evasions = buildList {
                val arr = json.optJSONArray("workingEvasions") ?: json.optJSONArray("working_evasions")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val value = arr.optString(i).trim()
                        if (value.isNotEmpty()) add(value)
                    }
                }
            }
            val echDns = (json.optString("bestEchDns").ifBlank { json.optString("recommended_ech_dns") })
                .trim().takeIf { it.isNotEmpty() }
            return NetworkPreFlightHint(
                quicBlocked = json.optBoolean("quicBlocked", json.optBoolean("quic_blocked")),
                dnsSpoofed = json.optBoolean("dnsSpoofed", json.optBoolean("dns_spoofed")),
                httpsRrStripped = json.optBoolean("httpsRrStripped", json.optBoolean("https_rr_stripped")),
                sniResetConfirmed = json.optBoolean("sniResetConfirmed", json.optBoolean("sni_reset_confirmed")),
                antiFragTrap = json.optBoolean("antiFragTrap", json.optBoolean("anti_frag_trap_detected")),
                workingEvasions = evasions,
                bestEvasionMethod = json.optString("bestEvasionMethod", json.optString("best_evasion_method")),
                bestEchDns = echDns,
                atMs = json.optLong("at", 0L),
            )
        }
    }
}

/**
 * Per-network cache for [NetworkPreFlightHint], mirroring [RouteMemory]'s
 * bounded JSON preference storage with a shorter TTL because ISP conditions
 * shift faster than proven routes.
 */
object PreFlightMemory {
    const val MAX_NETWORKS = 32
    const val TTL_MS = 4L * 60 * 60 * 1_000

    fun recall(stored: String?, network: String, nowMs: Long): NetworkPreFlightHint? {
        val hint = decode(stored)[network] ?: return null
        return hint.takeIf { it.atMs > 0L && nowMs - it.atMs in 0..TTL_MS }
    }

    fun remember(stored: String?, network: String, hint: NetworkPreFlightHint, nowMs: Long): String {
        val entries = decode(stored) + (network to hint.copy(atMs = nowMs))
        val json = JSONObject()
        entries.entries
            .sortedByDescending { it.value.atMs }
            .take(MAX_NETWORKS)
            .forEach { (key, value) -> json.put(key, value.toJson()) }
        return json.toString()
    }

    fun decode(stored: String?): Map<String, NetworkPreFlightHint> {
        if (stored.isNullOrBlank()) return emptyMap()
        return runCatching {
            val json = JSONObject(stored)
            json.keys().asSequence().mapNotNull { key ->
                val obj = json.optJSONObject(key) ?: return@mapNotNull null
                key to NetworkPreFlightHint.fromJson(obj)
            }.toMap()
        }.getOrDefault(emptyMap())
    }
}
