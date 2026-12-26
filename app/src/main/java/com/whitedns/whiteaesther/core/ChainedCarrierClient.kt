package com.whitedns.whiteaesther.core

import com.whitedns.whiteaesther.data.Carrier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Runs two carriers in sequence as a single [CarrierClient] for Automatic mode.
 *
 * Hop 1 leaves the local network; hop 2 receives hop 1's loopback SOCKS5 port
 * as its upstream and provides the final listener routed by mihomo.
 */
internal class ChainedCarrierClient(
    private val hop1Carrier: Carrier,
    private val hop1Factory: () -> CarrierClient,
    private val hop2Carrier: Carrier,
    private val hop2Factory: (upstreamPort: Int) -> CarrierClient,
) : CarrierClient {
    private val mutableState = MutableStateFlow(CarrierSnapshot())
    override val state: StateFlow<CarrierSnapshot> = mutableState.asStateFlow()

    @Volatile private var hop1: CarrierClient? = null
    @Volatile private var hop2: CarrierClient? = null
    @Volatile var hop1Port: Int = 0
        private set
    @Volatile override var socksAuth: SocksAuth? = null
        private set
    @Volatile private var stopped = false

    val activeHops: List<Pair<Carrier, CarrierClient>>
        get() = buildList {
            hop1?.let { add(hop1Carrier to it) }
            hop2?.let { add(hop2Carrier to it) }
        }

    override suspend fun start(timeoutMs: Long): Result<Int> {
        stopped = false
        mutableState.value = CarrierSnapshot(CarrierStage.CONNECTING)
        val startedAt = System.currentTimeMillis()

        val firstBudget = minOf((timeoutMs * 45L) / 100L, 30_000L).coerceAtLeast(15_000L)
        val first = hop1Factory().also { hop1 = it }
        val port1 = first.start(firstBudget).getOrElse { error ->
            stop()
            val reason = "${hop1Carrier.wireName}: ${error.message ?: "failed"}"
            mutableState.value = CarrierSnapshot(CarrierStage.FAILED, failure = reason)
            return Result.failure(IllegalStateException(reason))
        }
        if (stopped) {
            stop()
            return Result.failure(IllegalStateException("chain stopped during startup"))
        }
        hop1Port = port1

        val spent = System.currentTimeMillis() - startedAt
        val secondBudget = (timeoutMs - spent).coerceAtLeast(10_000L)
        val second = hop2Factory(port1).also { hop2 = it }
        val port2 = second.start(secondBudget).getOrElse { error ->
            stop()
            val reason = "${hop2Carrier.wireName}: ${error.message ?: "failed"}"
            mutableState.value = CarrierSnapshot(CarrierStage.FAILED, failure = reason)
            return Result.failure(IllegalStateException(reason))
        }
        if (stopped) {
            stop()
            return Result.failure(IllegalStateException("chain stopped during startup"))
        }

        socksAuth = second.socksAuth
        val pq = second.state.value.postQuantum ?: first.state.value.postQuantum
        mutableState.value = CarrierSnapshot(CarrierStage.CONNECTED, port2, postQuantum = pq)
        return Result.success(port2)
    }

    override fun stop() {
        stopped = true
        hop2?.let { runCatching { it.stop() } }
        hop1?.let { runCatching { it.stop() } }
        hop2 = null
        hop1 = null
        hop1Port = 0
        socksAuth = null
        if (mutableState.value.stage != CarrierStage.FAILED) {
            mutableState.value = CarrierSnapshot(CarrierStage.STOPPED)
        }
    }
}
