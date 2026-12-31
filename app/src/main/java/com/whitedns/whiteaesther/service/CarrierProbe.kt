package com.whitedns.whiteaesther.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.selects.select
import com.whitedns.whiteaesther.core.CarriedSocket
import com.whitedns.whiteaesther.core.SocksAuth

/** Verifies an HTTPS payload through the carrier with DNS delegated to SOCKS. */
object CarrierProbe {
    /**
     * Hosts to try, by name.
     *
     * Two, unrelated, so one exit that a single site refuses is not mistaken for
     * a route that carries nothing. Both are ordinary HTTPS on 443, which is
     * what a carrier has to carry before anything else matters.
     */
    private val TARGETS = listOf("www.cloudflare.com", "www.google.com")

    /** Tor's round trips are three relays long; this is a check, not a benchmark. */
    private const val TIMEOUT_MS = 20_000

    /**
     * True as soon as any target answers.
     *
     * The requests run outside this coroutine's scope on purpose: a blocking
     * socket read does not hear a cancellation, and a scope that waited for the
     * slow target to time out would turn the first answer into the last.
     */
    suspend fun works(socksPort: Int, targets: List<String> = TARGETS, auth: SocksAuth? = null): Boolean {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val pending: MutableList<Deferred<Boolean>> =
                targets.map { host -> scope.async { answers(host, socksPort, auth) } }.toMutableList()
            while (pending.isNotEmpty()) {
                val (done, reached) = select<Pair<Deferred<Boolean>, Boolean>> {
                    pending.forEach { attempt -> attempt.onAwait { attempt to it } }
                }
                if (reached) return true
                pending.remove(done)
            }
            return false
        } finally {
            scope.cancel()
        }
    }

    private fun answers(host: String, socksPort: Int, auth: SocksAuth?): Boolean = runCatching {
        val path = if (host == "www.cloudflare.com") "/cdn-cgi/trace" else "/robots.txt"
        val answer = CarriedSocket.request(host, path, socksPort, TIMEOUT_MS, auth = auth, responseLimit = 16_384)
        EngineLog.record(LogLevel.DEBUG, "auto", "carrier :$socksPort target=$host stage=payload status=${answer.status} bodyChars=${answer.body.length}")
        answer.status in 200..299 && answer.body.isNotEmpty()
    }.getOrElse { error ->
        logProbeFailure("auto", "carrier :$socksPort", host, error)
        false
    }
}
