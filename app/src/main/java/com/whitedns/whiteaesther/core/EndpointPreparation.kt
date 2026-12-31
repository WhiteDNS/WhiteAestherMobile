package com.whitedns.whiteaesther.core

import android.content.Context
import com.whitedns.whiteaesther.data.*
import com.whitedns.whiteaesther.service.EngineLog
import com.whitedns.whiteaesther.service.LogLevel
import com.whitedns.whiteaesther.service.NetworkIdentity
import kotlinx.coroutines.*
import org.json.JSONObject

data class EndpointPreparation(val config: String, val engine: PreparedEngine)

/** The same discovery policy as the Routes screen, with time reserved for connecting. */
class AutomaticEndpointPreparation(
    private val backend: EndpointDiscoveryBackend,
    private val provision: suspend (String) -> Result<Unit>,
    private val prepare: suspend (String) -> Result<PreparedEngine>,
    private val networkUnchanged: () -> Boolean = { true },
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    suspend fun run(
        base: String,
        budgetMillis: Long,
        hints: List<EndpointScanResult> = emptyList(),
        nextSni: String? = null,
        onUpdate: (DiscoveryUpdate) -> Unit = {},
    ): Result<EndpointPreparation> {
        val started = nowMillis()
        if (!networkUnchanged()) return Result.failure(IllegalStateException("network unavailable before identity preparation"))
        // Provision once before trying profiles. An enrollment failure must
        // not turn into five more attempts disguised as endpoint searches.
        val provisioned = provision(base)
        provisioned.exceptionOrNull()?.let { return Result.failure(it) }
        if (!networkUnchanged()) return Result.failure(IllegalStateException("network changed during identity preparation"))
        val settings = settings(base)
        val remaining = budgetMillis - (nowMillis() - started) - CONNECT_RESERVE_MS
        if (remaining <= 0) return Result.failure(IllegalStateException("identity preparation used the connection budget"))
        val discovered = EndpointDiscovery(backend, networkUnchanged, nowMillis).discover(
            settings, settings.transport, hints, budgetMillis = remaining, targetVerified = 1, automaticSni = true,
            nextSni = nextSni,
            fixedTransport = JSONObject(base).optBoolean("fixedTransport"),
            comparePaths = JSONObject(base).optBoolean("advancedDiscovery"),
            onUpdate = onUpdate,
        )
        if (!networkUnchanged() || discovered.stage != DiscoveryStage.COMPLETE) {
            return Result.failure(IllegalStateException("endpoint discovery cancelled or network changed"))
        }
        val selected = discovered.results.firstOrNull { it.successfulChecks > 0 }
            ?: return Result.failure(IllegalStateException(
                "automatic endpoint discovery found no traffic-verified route: " +
                    discovered.diagnostics.joinToString("; ").ifBlank { discovered.failureSummary },
            ))
        val config = JSONObject(configuration(base, selected.applyTo(settings)))
            .put("peerFallback", false).toString()
        return prepare(config).map { EndpointPreparation(config, it) }
    }

    companion object {
        const val CONNECT_RESERVE_MS = 10_000L

        fun settings(base: String): AppSettings {
            val json = JSONObject(base)
            val tls = JSONObject(base).put("splitSni", json.optBoolean("fragmentSni", true))
            // The automatic planner's shape is part of the tested recipe.
            if (json.optString("fragmentMode", "auto") == "auto" &&
                json.optString("helloShape") in listOf("records", "compact")) {
                tls.put("fragmentMode", json.getString("helloShape"))
            }
            return AppSettings(
                transport = TunnelProtocol.entries.firstOrNull { it.wireName == json.optString("transport") } ?: TunnelProtocol.H2,
                scanStrategy = ScanStrategy.entries.firstOrNull { it.wireName == json.optString("scanMode") } ?: ScanStrategy.BALANCED,
                addresses = AddressFamily.fromWire(json.optString("ipScan", "both")) ?: AddressFamily.DUAL,
                noizeProfile = json.optString("noize", "firewall"),
                fragmentTls = json.optBoolean("fragmentTls"),
                encryptedHello = json.optBoolean("encryptedHello"),
                tlsOptions = TlsOptions.decode(tls.toString()),
                tlsGroups = json.optString("tlsGroups"),
            )
        }

        /** Change only the tested recipe; retain identity, proxy, auth and routing policy. */
        fun configuration(base: String, settings: AppSettings): String {
            val json = JSONObject(base)
                .put("transport", settings.transport.wireName)
                .put("scanMode", settings.scanStrategy.wireName)
                .put("fragmentTls", settings.fragmentTls).put("encryptedHello", settings.encryptedHello)
                .put("tlsGroups", settings.tlsGroups).put("noize", settings.noizeProfile)
            if (json.optString("ipScan") !in listOf("v6", "6", "ipv6")) {
                json.put("ipScan", settings.addresses.wireName)
            }
            json.remove("peer")
            json.put("peerFallback", false)
            if (settings.customEndpoint.isNotBlank()) json.put("peer", settings.customEndpoint)
            settings.tlsOptions.applyTo(json)
            return json.toString()
        }
    }
}

/** Used by both the direct VPN engine and Aether's lane in the carrier race. */
suspend fun prepareEndpointEngine(context: Context, config: String, budgetMillis: Long): Result<EndpointPreparation> {
    val started = System.nanoTime() / 1_000_000
    val compatible = prepareCompatibleEndpoint(context, config, budgetMillis)
    val ready = compatible.getOrNull() ?: return compatible
    val remaining = budgetMillis - (System.nanoTime() / 1_000_000 - started)
    return Result.success(preferPostQuantumEndpoint(config, ready, remaining) { probe ->
        withContext(Dispatchers.IO) { NativeAetherBridge.prepare(probe) }.onSuccess {
            EngineLog.record(LogLevel.INFO, "pq", "MASQUE gateway validated with a post-quantum group")
        }.onFailure { error ->
            EngineLog.record(LogLevel.WARN, "pq", "MASQUE post-quantum check failed: ${error.message}")
        }
    })
}

internal suspend fun preferPostQuantumEndpoint(
    requestedConfig: String,
    compatible: EndpointPreparation,
    remainingMillis: Long,
    prepare: suspend (String) -> Result<PreparedEngine>,
): EndpointPreparation {
    val budget = (remainingMillis - 2_000).coerceAtMost(8_000)
    if (budget < 1_000) return compatible
    val selected = JSONObject(compatible.config)
    if (selected.optString("transport", "h2") !in listOf("h2", "h3") ||
        selected.optString("tlsGroups").isNotBlank() || selected.optString("tlsKeyShares").isNotBlank()
    ) return compatible

    val requested = JSONObject(requestedConfig)
    val maySearch = selected.optBoolean("peerFallback", true) &&
        (requested.optString("peer").isBlank() || requested.optBoolean("peerFallback", true))
    val probe = JSONObject(compatible.config).put("masquePqOnly", true)
        .put("peer", compatible.engine.peer).put("peerFallback", maySearch)
        .put("scanBudgetMillis", budget)
    val hybrid = prepare(probe.toString()).getOrNull() ?: return compatible
    if (!maySearch && hybrid.peer != compatible.engine.peer) return compatible
    return EndpointPreparation(selected.put("masquePqOnly", true).toString(), hybrid)
}

private suspend fun prepareCompatibleEndpoint(context: Context, config: String, budgetMillis: Long): Result<EndpointPreparation> {
    if (!JSONObject(config).optBoolean("advancedDiscovery")) {
        return withContext(Dispatchers.IO) { NativeAetherBridge.prepare(config) }.map { EndpointPreparation(config, it) }
    }
    return coroutineScope {
        val network = NetworkIdentity.current(context)
        var expired = false
        val sameNetwork = {
            val current = NetworkIdentity.current(context)
            !expired && current.online && current.key == network.key && current.handle == network.handle
        }
        val settings = AutomaticEndpointPreparation.settings(config)
        val memory = EndpointDiscoveryMemory(context)
        val customSni = settings.tlsOptions.masqueSniCandidates()
        var nextSni = memory.nextSni(network.key, settings)
        var lastPass = 0
        val watchdog = launch {
            val deadline = System.nanoTime() / 1_000_000 + budgetMillis
            while (isActive) {
                if (System.nanoTime() / 1_000_000 >= deadline || !sameNetwork()) {
                    expired = true
                    NativeAetherBridge.cancelPrepare()
                    NativeAetherBridge.cancelScan()
                }
                delay(100)
            }
        }
        try {
            AutomaticEndpointPreparation(
                backend = NativeEndpointDiscovery(context, sameNetwork) { AutomaticEndpointPreparation.configuration(config, it) },
                provision = { withContext(Dispatchers.IO) { NativeAetherBridge.provision(it) }.map { } },
                prepare = { withContext(Dispatchers.IO) { NativeAetherBridge.prepare(it) } },
                networkUnchanged = sameNetwork,
            ).run(config, budgetMillis, withContext(Dispatchers.IO) {
                val pinned = JSONObject(config).optString("peer").takeIf { it.isNotBlank() }?.let {
                    EndpointScanResult(it, 0, EndpointProbeProfile.from(settings))
                }
                listOfNotNull(pinned) + memory.read(network.key, settings)
            }, nextSni) { update ->
                if (!sameNetwork()) return@run
                // Resume the custom list on the next attempt when a short pass runs out of time.
                if (update.stage == DiscoveryStage.SEARCHING && update.pass != lastPass) {
                    lastPass = update.pass
                    val index = customSni.indexOf(update.profile?.tlsOptions?.masqueSni)
                    if (index >= 0 && settings.tlsOptions.masqueSni.isBlank()) {
                        nextSni = customSni[(index + 1) % customSni.size]
                        memory.write(network.key, settings, update.results, nextSni)
                    }
                }
                if (update.results.any { it.successfulChecks > 0 }) memory.write(network.key, settings, update.results, nextSni)
            }.also { result ->
                result.fold(
                    onSuccess = {
                        val chosen = JSONObject(it.config)
                        val sni = chosen.optString("masqueSni").ifBlank { "default" }
                        EngineLog.record(LogLevel.INFO, "auto-scanner", "traffic-verified ${chosen.optString("transport")} endpoint ${it.engine.peer}, SNI $sni")
                    },
                    onFailure = { EngineLog.record(LogLevel.WARN, "auto-scanner", it.message ?: "preparation failed") },
                )
            }
        } finally { watchdog.cancel() }
    }
}
