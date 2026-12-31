package com.whitedns.whiteaesther.service

import com.whitedns.whiteaesther.core.ChainConfig
import com.whitedns.whiteaesther.core.SocksAuth
import com.whitedns.whiteaesther.data.ChainSettings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteHealthTest {
    @Test fun uplinkWithoutUsefulDownlinkTriggersProbe() {
        val health = RouteHealth()
        val before = TrafficSample(received = 2000, sent = 1000)
        val uploading = TrafficSample(received = 2100, sent = 3000)
        assertTrue(health.needsProbe(before, uploading))
        assertFalse(health.needsProbe(before, uploading.copy(received = 4000)))
        assertFalse(health.needsProbe(before, before))
        assertFalse(health.needsProbe(before, uploading.copy(supported = false)))
    }

    @Test fun recoversAfterThreeFailuresAndClearsFailuresOnSuccess() {
        val health = RouteHealth()
        assertFalse(health.record(false))
        assertTrue(health.needsProbe(TrafficSample(), TrafficSample()))
        assertFalse(health.record(false))
        assertFalse(health.record(true))
        assertFalse(health.retrying)
        assertFalse(health.record(false))
        assertFalse(health.record(false))
        assertTrue(health.record(false))
    }

    @Test fun carrierProbeIsAuthenticatedAndSelectsTheExitGroup() {
        val config = ChainConfig.renderCarrier(
            ChainSettings(), 1819, probe = 1900 to SocksAuth("probe", "secret"),
        )
        assertTrue(config.contains("rules:\n  - IN-NAME,${ChainConfig.PROBE_LISTENER},${ChainConfig.EXIT_GROUP}\n"))
        assertTrue(config.contains("listen: 127.0.0.1, port: 1900"))
        assertTrue(config.contains("username: probe, password: secret"))
    }
}
