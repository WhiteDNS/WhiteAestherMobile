package com.whitedns.whiteaesther.core

import java.io.Closeable
import java.io.IOException

/** Holds mihomo's authenticated TCP/UDP entry point across a Psiphon restart. */
internal class RecoverablePsiphonExit : Closeable {
    val auth = SocksAuth.random()
    private val listener = PsiphonSocksProxy.newListener()
    val port: Int get() = listener.localPort
    private val lock = Any()
    @Volatile private var current: PsiphonSocksProxy? = null

    init {
        Thread({
            while (!listener.isClosed) {
                val socket = try { listener.accept() } catch (_: IOException) { break }
                val proxy = current
                if (proxy == null) runCatching { socket.close() } else proxy.accept(socket)
            }
        }, "psiphon-exit").apply { isDaemon = true; start() }
    }

    fun attach(stockSocksPort: Int?): Boolean {
        val retired = synchronized(lock) {
            if (listener.isClosed) return false
            val previous = current
            current = stockSocksPort?.let { PsiphonSocksProxy(it, auth) }
            previous
        }
        retired?.close()
        return true
    }

    suspend fun repair(
        outerHealthy: suspend () -> Boolean,
        restartExit: suspend () -> Int?,
        exitHealthy: suspend () -> Boolean,
    ): Boolean {
        if (!outerHealthy() || !attach(null)) return false
        val port = restartExit() ?: return false
        if (!attach(port)) return false
        var verified = false
        try {
            verified = exitHealthy()
            return verified
        } finally {
            if (!verified) attach(null)
        }
    }

    override fun close() {
        val retired = synchronized(lock) {
            runCatching { listener.close() }
            current.also { current = null }
        }
        retired?.close()
    }
}
