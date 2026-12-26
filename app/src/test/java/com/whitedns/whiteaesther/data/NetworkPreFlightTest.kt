package com.whitedns.whiteaesther.data

import com.whitedns.whiteaesther.core.EndpointDiscovery
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NetworkPreFlightTest {
    private val everything = AutoOptions(
        wholeDevice = true,
        chainAvailable = true,
        transportsAvailable = true,
        hasCustomBridges = false,
        engineCanSearchDeeper = true,
    )

    @Test
    fun preFlightMemoryRoundTripsExpiresAndEvictsOldest() {
        val hint = NetworkPreFlightHint(
            quicBlocked = true,
            antiFragTrap = true,
            workingEvasions = listOf("rec_hdr_split"),
            bestEchDns = "https://9.9.9.9/dns-query",
            atMs = 1_000L,
        )
        val stored = PreFlightMemory.remember(null, "cell:43211", hint, 1_000L)
        assertEquals(hint, PreFlightMemory.recall(stored, "cell:43211", 2_000L))
        assertNull(PreFlightMemory.recall(stored, "cell:43211", 1_000L + PreFlightMemory.TTL_MS + 1L))

        var many = stored
        for (i in 1..40) {
            many = PreFlightMemory.remember(many, "wifi:$i", hint, 10_000L + i)
        }
        val decoded = PreFlightMemory.decode(many)
        assertEquals(PreFlightMemory.MAX_NETWORKS, decoded.size)
        assertFalse(decoded.containsKey("cell:43211"))
        assertTrue(decoded.containsKey("wifi:40"))
    }

    @Test
    fun reorderForPreFlightPromotesHeaderSplitAndDemotesH3WithoutDroppingRoutes() {
        val baseline = AutoPlanner.aetherLane(everything)
        val hint = NetworkPreFlightHint(
            quicBlocked = true,
            antiFragTrap = true,
            workingEvasions = listOf("rec_hdr_split"),
            bestEchDns = "https://9.9.9.9/dns-query",
        )
        val reordered = AutoPlanner.aetherLane(everything.copy(preFlight = hint))
        assertEquals(baseline.toSet(), reordered.toSet())
        assertEquals(baseline.size, reordered.size)
        assertEquals(AutoRoute.AETHER_H2_HEADER_SPLIT, reordered.first())
        val h2CompactIdx = reordered.indexOf(AutoRoute.AETHER_H2_COMPACT)
        assertTrue(reordered.indexOf(AutoRoute.AETHER_H3_QUICK) > h2CompactIdx)
        assertTrue(reordered.indexOf(AutoRoute.AETHER_H3_ECH) > h2CompactIdx)
    }

    @Test
    fun reorderForPreFlightPromotesRecordsWhenSniResetBypassedByRecords() {
        val hint = NetworkPreFlightHint(
            sniResetConfirmed = true,
            workingEvasions = listOf("rec_split_2"),
        )
        val reordered = AutoPlanner.aetherLane(everything.copy(preFlight = hint))
        assertTrue(reordered.indexOf(AutoRoute.AETHER_H2_RECORDS) < reordered.indexOf(AutoRoute.AETHER_H2_QUICK))
    }

    @Test
    fun rememberedRouteOverridesPreFlightOrdering() {
        val hint = NetworkPreFlightHint(
            quicBlocked = true,
            antiFragTrap = true,
            workingEvasions = listOf("rec_hdr_split"),
        )
        val lane = AutoPlanner.aetherLane(everything.copy(preFlight = hint), remembered = AutoRoute.AETHER_H3_QUICK)
        assertEquals(AutoRoute.AETHER_H3_QUICK, lane.first())
    }

    @Test
    fun engineConfigInjectsPreFlightEchDnsOnlyWhenUserLeftItBlank() {
        val hint = NetworkPreFlightHint(bestEchDns = "https://9.9.9.9/dns-query")
        val blankBase = JSONObject().put("transport", "h2").put("echDns", "").toString()
        val injected = JSONObject(AutoPlanner.engineConfig(blankBase, AutoRoute.AETHER_H2_ECH, false, hint))
        assertEquals("https://9.9.9.9/dns-query", injected.getString("echDns"))

        val explicitBase = JSONObject().put("transport", "h2").put("echDns", "tcp://8.8.8.8:53").toString()
        val preserved = JSONObject(AutoPlanner.engineConfig(explicitBase, AutoRoute.AETHER_H2_ECH, false, hint))
        assertEquals("tcp://8.8.8.8:53", preserved.getString("echDns"))
    }

    @Test
    fun endpointDiscoveryProfilesRespectPreFlightHints() {
        val hint = NetworkPreFlightHint(quicBlocked = true, antiFragTrap = true)
        val profiles = EndpointDiscovery.profiles(AppSettings(transport = TunnelProtocol.AUTO), TunnelProtocol.H2, preFlight = hint)
        assertEquals(TlsFragmentMode.HEADER_SPLIT, profiles.first().fragmentMode)
        val firstH3 = profiles.indexOfFirst { it.transport == TunnelProtocol.H3 }
        val lastH2 = profiles.indexOfLast { it.transport == TunnelProtocol.H2 }
        assertTrue(firstH3 > lastH2)
    }

    @Test
    fun mixedChainsRespectIdentityPsiphonAndTransportGuards() {
        val bare = everything.copy(psiphonAvailable = false, transportsAvailable = false, hasAetherIdentity = false)
        assertEquals(listOf(AutoRoute.CHAIN_AETHER_TOR), AutoPlanner.mixedChainRoutes(bare))

        val full = everything.copy(psiphonAvailable = true, transportsAvailable = true, hasAetherIdentity = true, hasWorker = true, hasExitChainNodes = true)
        val mixed = AutoPlanner.mixedChainRoutes(full)
        assertEquals(6, mixed.size)
        assertTrue(AutoRoute.CHAIN_PSIPHON_AETHER in mixed)
        assertTrue(AutoRoute.CHAIN_TOR_AETHER in mixed)
        assertTrue(AutoRoute.WORKER in AutoPlanner.offeredRoutes(full))
        assertTrue(AutoRoute.EXIT_CHAIN_DIRECT in AutoPlanner.offeredRoutes(full))

        // Absolute worst-case pass stays strictly within the 15-minute ceiling.
        val worst = AutoPlanner.longestPassMs(AutoRoute.AETHER, full)
        assertTrue("worst pass ${worst / 1000}s exceeded 900s", worst <= 900_000L)
    }

    @Test
    fun rememberedMixedChainAndExitChainGoFirst() {
        val full = everything.copy(psiphonAvailable = true, transportsAvailable = true, hasAetherIdentity = true, hasExitChainNodes = true)
        val chainPlan = AutoPlanner.plan(AutoRoute.CHAIN_AETHER_PSIPHON, full)
        val firstStep = chainPlan.first() as AutoStep.Race
        assertEquals(listOf(AutoRoute.CHAIN_AETHER_PSIPHON), firstStep.lanes.single().routes)
        assertTrue(chainPlan.last() is AutoStep.DirectExitChain)

        val exitPlan = AutoPlanner.plan(AutoRoute.EXIT_CHAIN_DIRECT, full)
        assertTrue(exitPlan.first() is AutoStep.DirectExitChain)
    }

    @Test
    fun quicOpenWithSniResetPromotesUdpBeforeHeavyTcpWorkarounds() {
        val hint = NetworkPreFlightHint(quicBlocked = false, sniResetConfirmed = true)
        val lane = AutoPlanner.aetherLane(everything.copy(preFlight = hint))
        val heavyIdx = lane.indexOf(AutoRoute.AETHER_H2_AGGRESSIVE)
        assertTrue(lane.indexOf(AutoRoute.AETHER_H3_QUICK) < heavyIdx)
        assertTrue(lane.indexOf(AutoRoute.AETHER_WG) < heavyIdx)
    }
}
