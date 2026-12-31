package com.whitedns.whiteaesther.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.whitedns.whiteaesther.data.AppSettings
import com.whitedns.whiteaesther.data.Carrier
import com.whitedns.whiteaesther.data.EngineMode
import com.whitedns.whiteaesther.data.TunnelProtocol
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/**
 * The default: whole device, no per-app rules, everything carried.
 *
 * This is the configuration almost every user runs and the one nothing else
 * tests directly -- the split-tunnel tests all set a rule, and the protocol
 * tests care about which tunnel came up rather than what it carries. A
 * regression here is invisible to all of them and total for the user.
 *
 *     -Pandroid.testInstrumentationRunnerArguments.whole=true
 *     -Pandroid.testInstrumentationRunnerArguments.hold=90
 */
class WholeDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private val enabled: Boolean
        get() = InstrumentationRegistry.getArguments().getString("whole") == "true"

    private val holdSeconds: Long
        get() = InstrumentationRegistry.getArguments().getString("hold")?.toLongOrNull() ?: 0L

    @After
    fun tearDown() {
        AetherVpnService.stop(context)
        Thread.sleep(3_000)
    }

    @Test
    fun defaultsCarryEveryApp() {
        assumeTrue("needs a network and VPN consent", enabled)

        // Exactly what a fresh install connects with: no chain, no split tunnel,
        // nothing passed for either.
        val settings = AppSettings(mode = EngineMode.TUN)
        AetherVpnService.start(context, settings.toNativeJson(context), null, null)

        val deadline = System.currentTimeMillis() + 300_000
        while (System.currentTimeMillis() < deadline) {
            when (EngineStatusStore.status.value.stage) {
                EngineStage.CONNECTED -> {
                    if (holdSeconds > 0) Thread.sleep(holdSeconds * 1_000)
                    assertEquals(
                        "the tunnel did not stay up",
                        EngineStage.CONNECTED,
                        EngineStatusStore.status.value.stage,
                    )
                    // The engine explains itself as it works, and a diagnostics
                    // report without that says only that something failed. This
                    // is what makes a problem on hardware the developer does not
                    // hold something other than guesswork.
                    Thread.sleep(3_000)
                    org.junit.Assert.assertTrue(
                        "the engine log never reached the app",
                        EngineLog.entries.value.any { it.tag == "engine" },
                    )
                    return
                }
                EngineStage.ERROR -> throw AssertionError(
                    "whole device failed: ${EngineStatusStore.status.value.message}",
                )
                else -> Thread.sleep(500)
            }
        }
        throw AssertionError("whole device never connected")
    }

    @Test
    fun masqueCarriesHttpsAfterConnecting() {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue("needs a network and VPN consent", arguments.getString("vpnData") == "true")
        val protocol = if (arguments.getString("transport") == "h2") TunnelProtocol.H2 else TunnelProtocol.H3
        // Emulator hosts can share the tunnel's public exit. Bind the download
        // to the Android VPN network explicitly when testing in that setup.
        val bindVpnDownload = arguments.getString("bindVpnDownload") == "true"
        val directIp = if (bindVpnDownload) null else publicIp()
        val settings = AppSettings(mode = EngineMode.TUN, transport = protocol, automaticCarrier = false)
        AetherVpnService.start(context, settings.toNativeJson(context), null, null)
        val deadline = SystemClock.elapsedRealtime() + 120_000
        while (EngineStatusStore.status.value.stage != EngineStage.CONNECTED) {
            val status = EngineStatusStore.status.value
            assertTrue("MASQUE failed: ${status.message}", status.stage != EngineStage.ERROR)
            assertTrue("MASQUE did not connect: ${status.message}", SystemClock.elapsedRealtime() < deadline)
            Thread.sleep(250)
        }
        val connectedAt = SystemClock.elapsedRealtime()
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        for (elapsedSeconds in listOf(0L, 15L, 30L, 60L)) {
            Thread.sleep((connectedAt + elapsedSeconds * 1_000 - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            assertEquals("status at ${elapsedSeconds}s", EngineStage.CONNECTED, EngineStatusStore.status.value.stage)
            assertTrue(
                "Android did not route this process into the VPN at ${elapsedSeconds}s",
                connectivity.getNetworkCapabilities(connectivity.activeNetwork)
                    ?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true,
            )
            if (directIp != null) {
                assertNotEquals("HTTPS bypassed the VPN at ${elapsedSeconds}s", directIp, publicIp())
            }
        }
        val downloadNetwork = if (bindVpnDownload) {
            checkNotNull(connectivity.activeNetwork).also {
                assertTrue(connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true)
            }
        } else null
        assertHttpsDownload(downloadNetwork)
    }

    @Test
    fun psiphonProcessCanRestartWithoutRebuildingAether() {
        assumeTrue("needs a network and VPN consent", InstrumentationRegistry.getArguments().getString("psiphonRepair") == "true")
        val settings = AppSettings(
            mode = EngineMode.TUN,
            transport = TunnelProtocol.H2,
            automaticCarrier = false,
            carrier = Carrier.AETHER,
            secondCarrier = Carrier.PSIPHON,
        )
        AetherVpnService.start(context, settings.toNativeJson(context), carrier = settings.carrier, secondCarrier = settings.secondCarrier)
        val startupDeadline = SystemClock.elapsedRealtime() + 240_000
        while (EngineStatusStore.status.value.stage != EngineStage.CONNECTED) {
            val status = EngineStatusStore.status.value
            assertTrue("Chain failed: ${status.message}", status.stage != EngineStage.ERROR)
            assertTrue("Chain did not connect: ${status.message}", SystemClock.elapsedRealtime() < startupDeadline)
            Thread.sleep(250)
        }
        assertEquals(listOf(Carrier.AETHER, Carrier.PSIPHON), EngineStatusStore.status.value.path.map { it.carrier })
        val connectedAt = EngineStatusStore.status.value.connectedAtMillis
        val pid = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("pidof ${context.packageName}:psiphon"),
        ).bufferedReader().use { it.readText().trim().toInt() }
        android.os.Process.killProcess(pid)
        val recoveryDeadline = SystemClock.elapsedRealtime() + 95_000
        while (EngineLog.entries.value.none { it.message == "Psiphon exit recovered on the existing Aether tunnel" }) {
            assertTrue("No in-place Psiphon recovery", SystemClock.elapsedRealtime() < recoveryDeadline)
            Thread.sleep(250)
        }
        assertEquals(EngineStage.CONNECTED, EngineStatusStore.status.value.stage)
        assertEquals(connectedAt, EngineStatusStore.status.value.connectedAtMillis)
    }

    private fun assertHttpsDownload(network: Network?) {
        val length = 256 * 1024
        val connection = openHttps("https://speed.cloudflare.com/__down?bytes=$length", network)
        val deadline = SystemClock.elapsedRealtime() + 30_000
        try {
            assertEquals("HTTPS download response", 200, connection.responseCode)
            connection.inputStream.use { input ->
                val buffer = ByteArray(8192)
                var received = 0
                while (received < length) {
                    val read = try {
                        input.read(buffer, 0, minOf(buffer.size, length - received))
                    } catch (error: SocketTimeoutException) {
                        throw AssertionError("HTTPS download timed out after $received bytes", error)
                    }
                    assertTrue("HTTPS download stopped after $received bytes", read > 0)
                    received += read
                    assertTrue("HTTPS download stalled after $received bytes", SystemClock.elapsedRealtime() < deadline)
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun publicIp(): String {
        val connection = openHttps("https://api.ipify.org/")
        try {
            assertEquals("HTTPS response from the IP service", 200, connection.responseCode)
            return connection.inputStream.bufferedReader().use { it.readText().trim() }.also {
                assertTrue("HTTPS response did not contain an IPv4 address", it.matches(Regex("""\d{1,3}(\.\d{1,3}){3}""")))
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun openHttps(url: String, network: Network? = null): HttpsURLConnection {
        val target = URL(url)
        val connection = network?.openConnection(target, Proxy.NO_PROXY) ?: target.openConnection(Proxy.NO_PROXY)
        return (connection as HttpsURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 10_000
            useCaches = false
            setRequestProperty("Connection", "close")
        }
    }
}
