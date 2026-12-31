package com.whitedns.whiteaesther.core

import com.whitedns.whiteaesther.data.*
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AutomaticEndpointPreparationTest {
    private val base = """{"transport":"h3","scanMode":"balanced","mode":"proxy","configPath":"private.toml","upstreamProxy":"socks5://127.0.0.1:1234","listenPort":1819,"tlsCiphers":"cipher-policy","fragmentSni":false} """
    private val hit = EndpointScanResult("162.159.198.2:443", 30)
    private class Backend : EndpointDiscoveryBackend {
        val tried = mutableListOf<TunnelProtocol>()
        override suspend fun scan(settings: AppSettings, budgetMillis: Long, onProgress: (NativeScanProgress) -> Unit): Result<List<EndpointScanResult>> {
            tried += settings.transport
            return if (settings.transport == TunnelProtocol.H2) Result.success(listOf(EndpointScanResult("162.159.198.2:443", 30)))
                else Result.failure(IllegalStateException("UDP blocked"))
        }
        override suspend fun confirm(settings: AppSettings, budgetMillis: Long) = Result.success(EndpointScanResult(settings.customEndpoint, 30))
        override fun cancel() = Unit
    }

    @Test fun automaticConnectUsesTheVerifiedTcpRecipeAndPreservesIdentityAndProxy() = runTest {
        val backend = Backend()
        var registrations = 0
        var prepared: String? = null
        val result = AutomaticEndpointPreparation(backend,
            provision = { registrations++; Result.success(Unit) },
            prepare = { prepared = it; Result.success(PreparedEngine("172.16.0.2", "", hit.peer)) },
        ).run(base, 100_000).getOrThrow()
        assertEquals(1, registrations)
        assertEquals(listOf(TunnelProtocol.H3, TunnelProtocol.H2), backend.tried)
        val json = JSONObject(result.config)
        assertEquals("h2", json.getString("transport"))
        assertEquals(hit.peer, json.getString("peer"))
        assertFalse(json.getBoolean("peerFallback"))
        assertEquals("private.toml", json.getString("configPath"))
        assertEquals("socks5://127.0.0.1:1234", json.getString("upstreamProxy"))
        assertEquals("cipher-policy", json.getString("tlsCiphers"))
        assertFalse(json.getBoolean("fragmentSni"))
        assertEquals(result.config, prepared)
    }

    @Test fun retryOnH3DoesNotReuseOrScanH2WhenH3Fails() = runTest {
        val backend = Backend()
        val retry = JSONObject(base).put("fixedTransport", true).toString()
        val h2 = AutomaticEndpointPreparation.settings(base).copy(transport = TunnelProtocol.H2)
        val result = AutomaticEndpointPreparation(backend,
            provision = { Result.success(Unit) },
            prepare = { error("Retry must not start a tunnel on H2") },
        ).run(retry, 100_000, listOf(hit.copy(profile = EndpointProbeProfile.from(h2))))

        assertTrue(result.isFailure)
        assertTrue(backend.tried.isNotEmpty())
        assertTrue(backend.tried.all { it == TunnelProtocol.H3 })
    }

    @Test fun automaticComparisonSelectsFastestVerifiedProtocolAndAddressFamily() = runTest {
        val v6 = "[2606:4700::1]:443"
        val calls = mutableListOf<Pair<TunnelProtocol, AddressFamily>>()
        val backend = object : EndpointDiscoveryBackend {
            override suspend fun scan(settings: AppSettings, budgetMillis: Long, onProgress: (NativeScanProgress) -> Unit): Result<List<EndpointScanResult>> {
                calls += settings.transport to settings.addresses
                return Result.success(listOf(if (settings.addresses == AddressFamily.V6) EndpointScanResult(v6, 1) else hit))
            }
            override suspend fun confirm(settings: AppSettings, budgetMillis: Long): Result<EndpointScanResult> {
                if (settings.transport == TunnelProtocol.H3 && settings.customEndpoint == hit.peer) return Result.success(hit)
                if (settings.transport == TunnelProtocol.H2 && settings.customEndpoint == v6) return Result.success(EndpointScanResult(v6, 3))
                return Result.failure(IllegalStateException("handshake passed, payload failed"))
            }
            override fun cancel() = Unit
        }
        val result = AutomaticEndpointPreparation(backend,
            provision = { Result.success(Unit) },
            prepare = { Result.success(PreparedEngine("172.16.0.2", "", v6)) },
        ).run(JSONObject(base).put("advancedDiscovery", true).toString(), 60_000).getOrThrow()
        assertTrue(TunnelProtocol.H3 to AddressFamily.V6 in calls)
        assertTrue(TunnelProtocol.H2 to AddressFamily.V4 in calls)
        assertTrue(TunnelProtocol.H2 to AddressFamily.V6 in calls)
        val actual = JSONObject(result.config)
        assertEquals(v6, actual.getString("peer"))
        assertEquals("h2", actual.getString("transport"))
    }

    @Test fun identityFailureDoesNotStartScansOrTryRegisteringPerProfile() = runTest {
        val backend = Backend()
        var attempts = 0
        val result = AutomaticEndpointPreparation(backend,
            provision = { attempts++; Result.failure(IllegalStateException("registration on hold")) },
            prepare = { error("must not prepare") },
        ).run(base, 100_000)
        assertTrue(result.isFailure)
        assertEquals(1, attempts)
        assertTrue(backend.tried.isEmpty())
    }

    @Test fun automaticH2FallsBackToTheFirstSniThatCarriesTrafficWithinTheQuickBudget() = runTest {
        val scans = mutableListOf<String>()
        val checks = mutableListOf<String>()
        var elapsed = 0L
        val backend = object : EndpointDiscoveryBackend {
            override suspend fun scan(settings: AppSettings, budgetMillis: Long, onProgress: (NativeScanProgress) -> Unit): Result<List<EndpointScanResult>> {
                val sni = settings.tlsOptions.masqueSni
                scans += sni
                if (sni != "speed.cloudflare.com") elapsed += budgetMillis
                return Result.success(if (sni.isBlank()) emptyList() else listOf(hit))
            }

            override suspend fun confirm(settings: AppSettings, budgetMillis: Long): Result<EndpointScanResult> {
                val sni = settings.tlsOptions.masqueSni
                checks += sni
                if (sni == "speed.cloudflare.com") return Result.success(hit)
                elapsed += budgetMillis
                return Result.failure(IllegalStateException("handshake passed but no traffic"))
            }

            override fun cancel() = Unit
        }
        val result = AutomaticEndpointPreparation(backend,
            provision = { Result.success(Unit) },
            prepare = { Result.success(PreparedEngine("172.16.0.2", "", hit.peer)) },
            nowMillis = { elapsed },
        ).run(JSONObject(base).put("transport", "h2").toString(), 45_000).getOrThrow()

        assertEquals(listOf("", "chatgpt.com", "speed.cloudflare.com"), scans)
        assertEquals(listOf("chatgpt.com", "speed.cloudflare.com"), checks)
        assertEquals("speed.cloudflare.com", JSONObject(result.config).getString("masqueSni"))
    }

    @Test fun aManualSniAndIpv6OnlyDoNotUseTheFallbackPool() {
        val h2 = AppSettings(transport = TunnelProtocol.H2)
        val manual = h2.copy(tlsOptions = TlsOptions(masqueSni = "manual.example"))
        assertTrue(EndpointDiscovery.profiles(manual, TunnelProtocol.H2, automaticSni = true)
            .all { it.tlsOptions.masqueSni == "manual.example" })
        assertTrue(EndpointDiscovery.profiles(h2.copy(addresses = AddressFamily.V6), TunnelProtocol.H2, automaticSni = true)
            .all { it.tlsOptions.masqueSni.isBlank() })
    }

    @Test fun aCustomSniCanBeTriedWithEitherMasqueTransport() {
        val settings = AppSettings(
            transport = TunnelProtocol.H3,
            tlsOptions = TlsOptions(masqueSniPool = "sni.example"),
        )
        val recipes = EndpointDiscovery.profiles(settings, TunnelProtocol.H3, automaticSni = true)
            .filter { it.tlsOptions.masqueSni == "sni.example" }
        assertEquals(listOf(TunnelProtocol.H3, TunnelProtocol.H2), recipes.map { it.transport })
    }

    @Test fun aRememberedFallbackSniIsRecheckedBeforeScanning() = runTest {
        val config = JSONObject(base).put("transport", "h2").toString()
        val settings = AutomaticEndpointPreparation.settings(config).let {
            it.copy(tlsOptions = it.tlsOptions.copy(masqueSni = "chatgpt.com"))
        }
        val hint = hit.copy(profile = EndpointProbeProfile.from(settings))
        val backend = object : EndpointDiscoveryBackend {
            override suspend fun scan(settings: AppSettings, budgetMillis: Long, onProgress: (NativeScanProgress) -> Unit): Result<List<EndpointScanResult>> =
                error("a traffic-verified hint should avoid scanning")

            override suspend fun confirm(settings: AppSettings, budgetMillis: Long): Result<EndpointScanResult> {
                assertEquals("chatgpt.com", settings.tlsOptions.masqueSni)
                assertEquals(hit.peer, settings.customEndpoint)
                return Result.success(hit)
            }

            override fun cancel() = Unit
        }
        val result = AutomaticEndpointPreparation(backend,
            provision = { Result.success(Unit) },
            prepare = { Result.success(PreparedEngine("172.16.0.2", "", hit.peer)) },
        ).run(config, 30_000, listOf(hint)).getOrThrow()
        assertEquals("chatgpt.com", JSONObject(result.config).getString("masqueSni"))
    }

    @Test fun customListResumesAtTheNextNameAndPutsOnlyTheWinnerInTheTlsHostname() = runTest {
        val names = (1..20).map { "sni$it.example" }
        val scanned = mutableListOf<String>()
        val backend = object : EndpointDiscoveryBackend {
            override suspend fun scan(settings: AppSettings, budgetMillis: Long, onProgress: (NativeScanProgress) -> Unit): Result<List<EndpointScanResult>> {
                val name = settings.tlsOptions.masqueSni
                scanned += name
                return Result.success(if (name == names.last()) listOf(hit) else emptyList())
            }

            override suspend fun confirm(settings: AppSettings, budgetMillis: Long): Result<EndpointScanResult> = Result.success(hit)
            override fun cancel() = Unit
        }
        val json = JSONObject(base).put("transport", "h2").put("masqueSniPool", names.joinToString("\n"))
        val result = AutomaticEndpointPreparation(backend,
            provision = { Result.success(Unit) },
            prepare = { Result.success(PreparedEngine("172.16.0.2", "", hit.peer)) },
        ).run(json.toString(), 45_000, nextSni = names.last()).getOrThrow()

        assertEquals(listOf("", names.last()), scanned)
        assertEquals(names.last(), JSONObject(result.config).getString("masqueSni"))
    }

    @Test fun aChangedNetworkCannotSelectOrPrepareAnOldRoute() = runTest {
        val backend = Backend()
        val result = AutomaticEndpointPreparation(backend,
            provision = { Result.success(Unit) }, prepare = { error("must not prepare") },
            networkUnchanged = { false },
        ).run(base, 100_000)
        assertTrue(result.isFailure)
        assertTrue(backend.tried.isEmpty())
    }

    @Test fun identityCannotSpendTheTimeReservedForOpeningTheTunnel() = runTest {
        var clock = 0L
        val backend = Backend()
        val result = AutomaticEndpointPreparation(backend,
            provision = { clock = 40_000; Result.success(Unit) },
            prepare = { error("must not prepare") }, nowMillis = { clock },
        ).run(base, 45_000)
        assertTrue(result.isFailure)
        assertTrue(backend.tried.isEmpty())
    }

    @Test fun aRememberedEndpointIsRecheckedAndConnectsWithoutAnotherPoolScan() = runTest {
        val backend = Backend()
        val settings = AutomaticEndpointPreparation.settings(base)
        val hint = hit.copy(profile = EndpointProbeProfile.from(settings))
        val result = AutomaticEndpointPreparation(backend,
            provision = { Result.success(Unit) },
            prepare = { Result.success(PreparedEngine("172.16.0.2", "", hit.peer)) },
        ).run(base, 100_000, listOf(hint)).getOrThrow()
        assertTrue(backend.tried.isEmpty())
        assertEquals("h3", JSONObject(result.config).getString("transport"))
    }

    @Test fun explicitIpv6AndFragmentShapeSurviveTheRecipeConversion() {
        val ipv6 = JSONObject(base).put("ipScan", "v6").put("fragmentTls", true)
            .put("helloShape", "compact").toString()
        val result = JSONObject(AutomaticEndpointPreparation.configuration(ipv6, AutomaticEndpointPreparation.settings(ipv6)))
        assertEquals("v6", result.getString("ipScan"))
        assertEquals("compact", result.getString("helloShape"))
        assertEquals("compact", result.getString("fragmentMode"))
    }

    @Test fun postQuantumPreflightUsesTheHybridPeerAndCarriesThatPolicyIntoTheConnection() = runTest {
        val compatible = EndpointPreparation(base, PreparedEngine("172.16.0.2", "", hit.peer))
        val hybrid = PreparedEngine("172.16.0.2", "", "162.159.197.3:443")
        val chosen = preferPostQuantumEndpoint(base, compatible, 20_000) { config ->
            val probe = JSONObject(config)
            assertTrue(probe.getBoolean("masquePqOnly"))
            assertEquals(hit.peer, probe.getString("peer"))
            assertTrue(probe.getBoolean("peerFallback"))
            assertEquals(8_000L, probe.getLong("scanBudgetMillis"))
            Result.success(hybrid)
        }
        assertEquals(hybrid, chosen.engine)
        assertTrue(JSONObject(chosen.config).getBoolean("masquePqOnly"))
    }

    @Test fun postQuantumPreflightPreservesExplicitSettingsAndTheVerifiedFallback() = runTest {
        val pinned = JSONObject(base).put("peer", hit.peer).put("peerFallback", false).toString()
        val compatible = EndpointPreparation(pinned, PreparedEngine("172.16.0.2", "", hit.peer))
        val chosen = preferPostQuantumEndpoint(pinned, compatible, 5_000) { config ->
            val probe = JSONObject(config)
            assertFalse(probe.getBoolean("peerFallback"))
            assertEquals(3_000L, probe.getLong("scanBudgetMillis"))
            Result.failure(IllegalStateException("no hybrid endpoint"))
        }
        assertSame(compatible, chosen)

        val manual = compatible.copy(config = JSONObject(pinned).put("tlsGroups", "X25519").toString())
        assertSame(manual, preferPostQuantumEndpoint(pinned, manual, 20_000) { error("manual TLS policy") })
        assertSame(compatible, preferPostQuantumEndpoint(pinned, compatible, 2_000) { error("no budget") })
    }
}
