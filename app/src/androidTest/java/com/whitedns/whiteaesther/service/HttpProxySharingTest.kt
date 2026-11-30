package com.whitedns.whiteaesther.service

import android.util.Base64
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.whitedns.whiteaesther.data.AppSettings
import com.whitedns.whiteaesther.data.EngineMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.Socket

/**
 * The shared proxy port answers HTTP clients too, behind the same password.
 *
 * Needs a network, so it runs only when asked:
 *
 *     -e httpshare true
 */
class HttpProxySharingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val arguments = InstrumentationRegistry.getArguments()

    @After
    fun tearDown() {
        AetherVpnService.stop(context)
        Thread.sleep(3_000)
    }

    @Test
    fun httpClientsShareTheTunnelWithThePassword() {
        assumeTrue("needs a network", arguments.getString("httpshare") == "true")

        // Proxy mode puts no interface up, so this process still leaves directly.
        // A raw socket: the app's network policy refuses cleartext through URL.
        val real = Socket("api.ipify.org", 80).use { socket ->
            socket.soTimeout = 20_000
            socket.getOutputStream().write("GET / HTTP/1.1\r\nHost: api.ipify.org\r\nConnection: close\r\n\r\n".toByteArray())
            socket.getInputStream().bufferedReader().readText().substringAfter("\r\n\r\n", "").trim()
        }
        check(real.isNotEmpty()) { "no network before connecting" }

        val settings = AppSettings(
            mode = EngineMode.PROXY,
            lanSharing = true,
            lanUsername = "phone",
            lanPassword = "s3cret",
        )
        AetherVpnService.start(
            context, settings.toNativeJson(context), settings.chainForService().encode(), settings.splitTunnel.encode(),
            carrier = settings.carrier, secondCarrier = settings.secondCarrier, automatic = settings.automaticCarrier,
        )
        awaitConnected()
        Thread.sleep(3_000)
        val port = settings.proxyPort
        val signIn = "Proxy-Authorization: Basic " +
            Base64.encodeToString("phone:s3cret".toByteArray(), Base64.NO_WRAP) + "\r\n"

        val refused = exchange(port, "CONNECT api.ipify.org:443 HTTP/1.1\r\nHost: api.ipify.org:443\r\n\r\n")
        assertTrue("no password: $refused", refused.startsWith("HTTP/1.1 407 "))
        val wrong = exchange(
            port,
            "CONNECT api.ipify.org:443 HTTP/1.1\r\nProxy-Authorization: Basic " +
                Base64.encodeToString("phone:guess".toByteArray(), Base64.NO_WRAP) + "\r\n\r\n",
        )
        assertTrue("wrong password: $wrong", wrong.startsWith("HTTP/1.1 407 "))

        // Plain HTTP: the absolute form a proxy client sends, answered by the origin.
        val plain = exchange(port, "GET http://api.ipify.org/ HTTP/1.1\r\nHost: api.ipify.org\r\n$signIn\r\n")
        val plainIp = plain.substringAfter("\r\n\r\n", "").trim()
        Log.i(TAG, "plain http through the share: '$plainIp', real '$real'")
        assertTrue("plain http: $plain", plain.startsWith("HTTP/1.1 200"))
        assertTrue("plain http body: $plainIp", plainIp.isNotEmpty())
        assertNotEquals("plain http left outside the tunnel", real, plainIp)

        // CONNECT, then TLS end to end, as a browser does for https.
        val tlsIp = Socket().use { raw ->
            raw.soTimeout = 20_000
            raw.connect(InetSocketAddress("127.0.0.1", port), 10_000)
            raw.getOutputStream().write(
                "CONNECT api.ipify.org:443 HTTP/1.1\r\nHost: api.ipify.org:443\r\n$signIn\r\n".toByteArray(),
            )
            val status = readHead(raw)
            assertTrue("connect: $status", status.startsWith("HTTP/1.1 200"))
            (javax.net.ssl.SSLSocketFactory.getDefault() as javax.net.ssl.SSLSocketFactory)
                .createSocket(raw, "api.ipify.org", 443, true).use { tls ->
                    tls.getOutputStream().write(
                        "GET / HTTP/1.1\r\nHost: api.ipify.org\r\nConnection: close\r\n\r\n".toByteArray(),
                    )
                    tls.getInputStream().bufferedReader().readText().substringAfter("\r\n\r\n", "").trim()
                }
        }
        Log.i(TAG, "https through the share: '$tlsIp', real '$real'")
        assertTrue("https body empty", tlsIp.isNotEmpty())
        assertNotEquals("https left outside the tunnel", real, tlsIp)
        assertEquals("both ways leave by the same exit", plainIp, tlsIp)
    }

    private fun exchange(port: Int, request: String): String = Socket().use { socket ->
        socket.soTimeout = 20_000
        socket.connect(InetSocketAddress("127.0.0.1", port), 10_000)
        socket.getOutputStream().write(request.toByteArray())
        socket.getInputStream().bufferedReader().readText()
    }

    /** The response head of a CONNECT, read byte by byte so the tunnel after it is untouched. */
    private fun readHead(socket: Socket): String {
        val input = socket.getInputStream()
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) {
            val next = input.read()
            if (next < 0) break
            head.append(next.toChar())
        }
        return head.toString()
    }

    private fun awaitConnected() {
        val deadline = System.currentTimeMillis() + 600_000
        while (System.currentTimeMillis() < deadline) {
            when (EngineStatusStore.status.value.stage) {
                EngineStage.CONNECTED -> return
                EngineStage.ERROR -> throw AssertionError("failed: ${EngineStatusStore.status.value.message}")
                else -> Thread.sleep(500)
            }
        }
        throw AssertionError("never connected")
    }

    private companion object {
        const val TAG = "HttpProxySharingTest"
    }
}
