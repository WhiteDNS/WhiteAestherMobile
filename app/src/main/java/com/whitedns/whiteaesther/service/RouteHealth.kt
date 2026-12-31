package com.whitedns.whiteaesther.service

import android.net.DnsResolver
import android.net.Network
import android.os.Build
import android.os.CancellationSignal
import androidx.annotation.RequiresApi
import com.whitedns.whiteaesther.core.CarriedSocket
import com.whitedns.whiteaesther.core.SocksAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URL
import kotlin.coroutines.resume

internal class RouteHealth {
    private var failures = 0
    val retrying: Boolean get() = failures > 0

    fun needsProbe(previous: TrafficSample, current: TrafficSample): Boolean =
        retrying || (previous.supported && current.supported &&
            current.sent - previous.sent >= 1024 && current.received - previous.received in 0..1023)

    fun record(healthy: Boolean): Boolean {
        failures = if (healthy) 0 else failures + 1
        return failures >= 3
    }
}

internal class RouteProbe private constructor(
    val label: String,
    private val request: suspend (URL) -> Boolean,
) {
    suspend fun works(): Boolean {
        val scope = CoroutineScope(Dispatchers.IO)
        try {
            return withTimeoutOrNull(12_000) {
                val pending = targets.map { url ->
                    scope.async {
                        val started = android.os.SystemClock.elapsedRealtime()
                        val answered = runCatching { request(url) }.getOrElse {
                            if (it is kotlinx.coroutines.CancellationException) throw it
                            logProbeFailure("health", label, url.host, it)
                            false
                        }
                        val elapsed = android.os.SystemClock.elapsedRealtime() - started
                        EngineLog.record(LogLevel.DEBUG, "health", "$label target=${url.host} payload=$answered elapsedMs=$elapsed")
                        answered
                    }
                }.toMutableList()
                while (pending.isNotEmpty()) {
                    val (attempt, answered) = select {
                        pending.forEach { task -> task.onAwait { task to it } }
                    }
                    if (answered) return@withTimeoutOrNull true
                    pending.remove(attempt)
                }
                false
            } ?: false
        } finally {
            scope.cancel()
        }
    }

    companion object {
        private const val TIMEOUT_MS = 4_000
        private val targets = listOf(
            URL("https://www.cloudflare.com/cdn-cgi/trace"),
            URL("https://www.google.com/robots.txt"),
        )

        fun tun(network: Network) = RouteProbe("TUN DNS + HTTPS") { url ->
            val addresses = if (Build.VERSION.SDK_INT >= 29) queryDns(network, url.host)
            else CarriedSocket.atStage("dns") { network.getAllByName(url.host).toList() }
            EngineLog.record(LogLevel.DEBUG, "health", "TUN stage=dns target=${url.host} handle=${network.networkHandle} answers=${addresses.size}")
            val preferred = addresses.distinctBy { it.address.size }
            for (address in preferred + (addresses - preferred.toSet())) {
                currentCoroutineContext().ensureActive()
                try {
                    val answer = CarriedSocket.atStage("tcp") { network.socketFactory.createSocket() }.use { socket ->
                        CarriedSocket.atStage("tcp") { socket.connect(InetSocketAddress(address, url.port.takeIf { it > 0 } ?: 443), TIMEOUT_MS) }
                        socket.soTimeout = TIMEOUT_MS
                        CarriedSocket.verifiedTls(socket, url.host, 443).use {
                            CarriedSocket.requestOn(it, url.host, url.file, responseLimit = 16_384)
                        }
                    }
                    EngineLog.record(LogLevel.DEBUG, "health", "TUN stage=payload target=${url.host} status=${answer.status} bodyChars=${answer.body.length}")
                    if (answer.status in 200..299 && answer.body.isNotEmpty()) return@RouteProbe true
                } catch (error: IOException) {
                    logProbeFailure("health", "TUN IPv${if (address.address.size == 4) 4 else 6}", url.host, error)
                }
            }
            false
        }

        @RequiresApi(29)
        private suspend fun queryDns(network: Network, host: String): List<InetAddress> = suspendCancellableCoroutine { result ->
            val cancellation = CancellationSignal()
            result.invokeOnCancellation { cancellation.cancel() }
            DnsResolver.getInstance().query(
                network, host, DnsResolver.FLAG_NO_CACHE_LOOKUP, { it.run() }, cancellation,
                object : DnsResolver.Callback<List<InetAddress>> {
                    override fun onAnswer(answer: List<InetAddress>, rcode: Int) {
                        EngineLog.record(LogLevel.DEBUG, "health", "TUN stage=dns target=$host rcode=$rcode answers=${answer.size}")
                        result.resume(if (rcode == 0) answer else emptyList())
                    }

                    override fun onError(error: DnsResolver.DnsException) {
                        EngineLog.record(LogLevel.DEBUG, "health", "TUN stage=dns target=$host resolverError=${error.code}")
                        result.resume(emptyList())
                    }
                },
            )
        }

        // SOCKS receives the hostname and resolves it on the selected route.
        fun socks(port: Int, auth: SocksAuth?, label: String) = RouteProbe(label) { url ->
            val answer = CarriedSocket.request(
                url.host, url.file, port, TIMEOUT_MS, auth = auth, responseLimit = 16_384,
            )
            EngineLog.record(LogLevel.DEBUG, "health", "$label stage=payload target=${url.host} status=${answer.status} bodyChars=${answer.body.length}")
            answer.status in 200..299 && answer.body.isNotEmpty()
        }
    }
}

internal fun logProbeFailure(category: String, label: String, host: String, error: Throwable) {
    val failure = error as? CarriedSocket.ProbeFailure
    EngineLog.record(LogLevel.DEBUG, category,
        "$label target=$host stage=${failure?.stage ?: "unknown"} error=${failure?.kind ?: error.javaClass.simpleName} ${error.message.orEmpty()}")
}
