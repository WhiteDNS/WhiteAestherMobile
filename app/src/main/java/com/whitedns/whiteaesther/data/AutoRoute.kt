package com.whitedns.whiteaesther.data

import org.json.JSONObject
import java.security.MessageDigest

/**
 * One way out that Automatic knows how to try.
 *
 * Finer than [Carrier], because for Tor the carrier is not the whole answer: the
 * same network can block Tor outright and let snowflake through, so each bridge
 * mode is a route of its own -- tried, failed and remembered separately. The
 * same goes for Aether's two framings: the network one user sent a log from
 * reached Cloudflare over QUIC and not over TCP, and another, on mobile data,
 * the other way round.
 */
enum class AutoRoute(
    val wireName: String,
    val carrier: Carrier,
    val torBridge: TorBridge? = null,
    /** For the engine racing as a carrier: which framing, or null for the user's own. */
    val engineTransport: String? = null,
    /** For the engine racing as a carrier: the user's search depth rather than the quick one. */
    val fullSearch: Boolean = false,
    /**
     * Split the TLS ClientHello, or null to leave the user's setting alone.
     *
     * A tactic, not a framing. Inspection that blocks on the SNI generally reads
     * only the first segment, so splitting it is what gets a handshake past a
     * network filtering by hostname -- and it applies to the TCP framing, which
     * is the one that has a ClientHello to split.
     */
    val fragmentTls: Boolean? = null,
    /**
     * Ask for an Encrypted Client Hello, or null to leave the user's setting.
     *
     * The other half of the same problem: fragmentation hides the SNI from an
     * inspector that reassembles nothing, ECH hides it from one that does.
     */
    val encryptedHello: Boolean? = null,
    val helloShape: String? = null,
    val engineIpScan: String? = null,
    /** Second hop carrier for mixed two-hop routes tried during Automatic escalation. */
    val secondCarrier: Carrier? = null,
    /** Optional obfuscation profile override for adaptive solo rungs. */
    val noizeProfile: String? = null,
    /** Optional clean SNI override (applied only when user left masqueSni blank). */
    val masqueSni: String? = null,
    /** Optional TLS GREASE toggle override for aggressive DPI bypass rungs. */
    val disableGrease: Boolean? = null,
) {
    /**
     * The engine on the interface, as a session carried by Aether alone has
     * always run. Never raced -- see [AutoStep.Engine] -- and what every Aether
     * route that wins is planned as, so the next connect on that network takes
     * the direct path, carrying what that route carried.
     */
    AETHER("aether", Carrier.AETHER),

    // The engine as one runner in a race: a listener on loopback behind the
    // race's interface, like the carriers beside it. One framing and one depth
    // each, so a network that answers only one of them is found in the time
    // it takes to search that one.
    AETHER_H3_QUICK("aether-h3-quick", Carrier.AETHER, engineTransport = "h3"),
    AETHER_H2_QUICK("aether-h2-quick", Carrier.AETHER, engineTransport = "h2"),

    // The same two framings, carrying the tactic that framing has.
    //
    // These replace a second pass at greater search depth, and the trade is
    // deliberate. Depth buys a larger share of a pool of addresses; since the
    // engine started trying the endpoint Cloudflare assigns before searching at
    // all, that pool is rarely where the answer is. What was untried was the
    // handshake itself -- and the settings that change it sat in Advanced,
    // waiting for a user to guess, which is exactly the decision Automatic
    // exists to take away from them.
    AETHER_H2_FRAGMENT(
        "aether-h2-fragment",
        Carrier.AETHER,
        engineTransport = "h2",
        fragmentTls = true,
    ),
    AETHER_H3_ECH(
        "aether-h3-ech",
        Carrier.AETHER,
        engineTransport = "h3",
        encryptedHello = true,
    ),
    AETHER_H2_ECH("aether-h2-ech", Carrier.AETHER, engineTransport = "h2", encryptedHello = true),

    AETHER_H2_RECORDS("aether-h2-records", Carrier.AETHER, engineTransport = "h2", fragmentTls = true, helloShape = "records"),
    AETHER_H2_COMPACT("aether-h2-compact", Carrier.AETHER, engineTransport = "h2", fragmentTls = true, helloShape = "compact"),
    AETHER_H2_HEADER_SPLIT("aether-h2-header-split", Carrier.AETHER, engineTransport = "h2", fragmentTls = true, helloShape = "header-split"),
    AETHER_H2_CLEAN_SNI(
        "aether-h2-clean-sni",
        Carrier.AETHER,
        engineTransport = "h2",
        fragmentTls = true,
        helloShape = "header-split",
        masqueSni = "speed.cloudflare.com",
    ),
    AETHER_H2_AGGRESSIVE(
        "aether-h2-aggressive",
        Carrier.AETHER,
        engineTransport = "h2",
        fragmentTls = true,
        helloShape = "records",
        noizeProfile = "aggressive",
        disableGrease = true,
    ),
    AETHER_H2_IPV4("aether-h2-ipv4", Carrier.AETHER, engineTransport = "h2", fragmentTls = true, engineIpScan = "v4"),
    AETHER_H2_IPV6("aether-h2-ipv6", Carrier.AETHER, engineTransport = "h2", engineIpScan = "v6"),
    AETHER_WG("aether-wg", Carrier.AETHER, engineTransport = "wg", noizeProfile = "aggressive"),
    AETHER_WIW("aether-wiw", Carrier.AETHER, engineTransport = "wiw", noizeProfile = "aggressive"),
    AETHER_WOM("aether-wom", Carrier.AETHER, engineTransport = "wom"),

    /** One deep search, kept for the network whose answer really is in the pool. */
    AETHER_H2_FULL("aether-h2-full", Carrier.AETHER, engineTransport = "h2", fullSearch = true),

    /**
     * Two nested MASQUE hops, for a network that has learnt to recognise one.
     *
     * A quick search for the outer edge rather than a deep one: the outer hop
     * dials the same addresses every other MASQUE lane does, and what this
     * route costs is the inner handshakes through it, not the search.
     */
    AETHER_MIM("aether-mim", Carrier.AETHER, engineTransport = "mim"),

    /** The engine racing on a transport the user fixed -- WireGuard, say -- searched as they set it. */
    AETHER_AS_SET("aether-as-set", Carrier.AETHER, fullSearch = true),

    PSIPHON("psiphon", Carrier.PSIPHON),
    WORKER("worker", Carrier.WORKER),
    TOR_CUSTOM("tor-custom", Carrier.TOR, TorBridge.CUSTOM),
    TOR_SNOWFLAKE("tor-snowflake", Carrier.TOR, TorBridge.SNOWFLAKE),
    TOR_OBFS4("tor-obfs4", Carrier.TOR, TorBridge.OBFS4),
    TOR_DIRECT("tor-direct", Carrier.TOR, TorBridge.NONE),

    // Mixed two-hop chains escalated after the solo race.
    CHAIN_AETHER_PSIPHON("chain-aether-psiphon", Carrier.AETHER, secondCarrier = Carrier.PSIPHON, engineTransport = "h2"),
    CHAIN_PSIPHON_AETHER("chain-psiphon-aether", Carrier.PSIPHON, secondCarrier = Carrier.AETHER, engineTransport = "h2"),
    CHAIN_AETHER_TOR("chain-aether-tor", Carrier.AETHER, secondCarrier = Carrier.TOR, engineTransport = "h2", torBridge = TorBridge.NONE),
    CHAIN_PSIPHON_TOR("chain-psiphon-tor", Carrier.PSIPHON, secondCarrier = Carrier.TOR, torBridge = TorBridge.NONE),
    CHAIN_TOR_PSIPHON("chain-tor-psiphon", Carrier.TOR, secondCarrier = Carrier.PSIPHON, torBridge = TorBridge.SNOWFLAKE),
    CHAIN_TOR_AETHER("chain-tor-aether", Carrier.TOR, secondCarrier = Carrier.AETHER, engineTransport = "h2", torBridge = TorBridge.SNOWFLAKE),

    /** Last-resort direct connection through the user's configured Exit Chain nodes. */
    EXIT_CHAIN_DIRECT("exit-chain-direct", Carrier.PROXY),
    ;

    /** True for mixed two-hop routes pairing two distinct carriers. */
    val isChain: Boolean get() = secondCarrier != null

    /** True when this route can carry UDP datagrams end-to-end. */
    val effectiveCarriesUdp: Boolean get() = carrier.carriesUdp && (secondCarrier?.carriesUdp ?: true)

    /** True for the engine running as a solo carrier in a race rather than on the interface. */
    val racesEngine: Boolean get() = carrier == Carrier.AETHER && secondCarrier == null && this != AETHER

    /**
     * What a win means for the next plan on that network: any solo Aether route
     * sends it down the direct path first. Mixed chains keep their own identity.
     */
    val plannedAs: AutoRoute get() = if (carrier == Carrier.AETHER && secondCarrier == null) AETHER else this

    companion object {
        fun fromWire(name: String?): AutoRoute? = entries.firstOrNull { it.wireName == name }

        /**
         * The Aether route that describes what an engine configuration ran: its
         * framing, the tactic it carried, and for H2 how deep it looked.
         *
         * Read off the configuration rather than off the route that was asked
         * for. A rung that sets no tactic leaves the user's own in place, and a
         * user who turned fragmentation on by hand got out with it -- which is
         * the thing the next connect has to repeat.
         */
        fun ofEngineConfig(configJson: String): AutoRoute {
            val json = runCatching { JSONObject(configJson) }.getOrNull() ?: return AETHER_AS_SET
            return when (json.optString("transport")) {
                "h2" -> when {
                    json.optString("ipScan") == "v6" -> AETHER_H2_IPV6
                    json.optString("ipScan") == "v4" -> AETHER_H2_IPV4
                    json.optString("helloShape") == "header-split" &&
                        json.optString("masqueSni") == "speed.cloudflare.com" -> AETHER_H2_CLEAN_SNI
                    json.optString("helloShape") == "records" &&
                        json.optString("noize") == "aggressive" &&
                        json.optBoolean("disableGrease") -> AETHER_H2_AGGRESSIVE
                    json.optString("helloShape") == "records" -> AETHER_H2_RECORDS
                    json.optString("helloShape") == "compact" -> AETHER_H2_COMPACT
                    json.optString("helloShape") == "header-split" -> AETHER_H2_HEADER_SPLIT
                    json.optBoolean("encryptedHello") -> AETHER_H2_ECH
                    json.optBoolean("fragmentTls") -> AETHER_H2_FRAGMENT
                    json.optString("scanMode") == "turbo" -> AETHER_H2_QUICK
                    else -> AETHER_H2_FULL
                }
                "h3" -> if (json.optBoolean("encryptedHello")) AETHER_H3_ECH else AETHER_H3_QUICK
                "wg" -> if (json.optString("noize") == "aggressive") AETHER_WG else AETHER_AS_SET
                "wiw" -> if (json.optString("noize") == "aggressive") AETHER_WIW else AETHER_AS_SET
                "mim" -> AETHER_MIM
                "wom" -> AETHER_WOM
                else -> AETHER_AS_SET
            }
        }
    }
}

/** One stage of an automatic connect. */
sealed interface AutoStep {
    /**
     * The engine on the interface, exactly as a session carried by Aether alone
     * has always run -- given a budget instead of its usual eight retries.
     *
     * Not raced against the carriers. Once the engine's interface is up it
     * carries this package's other processes too, and Psiphon and Tor run in
     * two of them: a carrier started beside it would be dialling out through a
     * tunnel that does not work yet. Inside a race the engine runs as a carrier
     * instead, behind the race's interface like the others.
     */
    data class Engine(val budgetMs: Long, val deep: Boolean) : AutoStep

    /** Routes tried side by side; the first one to carry traffic wins. */
    data class Race(val lanes: List<Lane>) : AutoStep

    /** Last-resort direct connection through the user's configured Exit Chain nodes. */
    data class DirectExitChain(val budgetMs: Long) : AutoStep
}

/**
 * Routes tried one after another, starting [startAfterMs] into the race -- or
 * sooner, the moment every lane already running has run out -- and round
 * again while the search has time for them; see [AutoPlanner.fitsAgain].
 *
 * Lanes rather than one list because different carriers can be tried at once,
 * while two routes of one carrier cannot: there is one engine and one tor.
 */
data class Lane(val routes: List<AutoRoute>, val startAfterMs: Long)

/** What this phone and this build can try at all. */
data class AutoOptions(
    /** Psiphon and Tor carry the whole device or nothing. */
    val wholeDevice: Boolean,
    /** Without mihomo nothing can route the interface into a carrier. */
    val chainAvailable: Boolean,
    /** snowflake and lyrebird are in this build. */
    val transportsAvailable: Boolean,
    /** The user has bridges of their own saved. */
    val hasCustomBridges: Boolean,
    /**
     * The engine's transport is one of the two MASQUE framings or Automatic,
     * so both framings can be tried. False for WireGuard and WARP-in-WARP.
     */
    val engineCanSearchDeeper: Boolean,
    /** The engine has connected on this phone before, on some network. */
    val engineWorkedBefore: Boolean = false,
    /** The framing that last connected on this phone, when it was one of the two. */
    val provenFraming: String? = null,
    /** On mobile data rather than Wi-Fi or a cable. */
    val onMobileData: Boolean = false,
    /**
     * What the engine said the last time it failed on this network.
     *
     * Read for one purpose: a failure that names its own remedy should move the
     * rung carrying that remedy to the front. Everything else about it is left
     * alone -- guessing from a message is how a planner ends up with rules
     * nobody can predict.
     */
    val lastEngineFailure: String? = null,
    /**
     * The engine went first on this network recently and did not connect.
     *
     * The only thing this suppresses is going first. The engine still races in
     * the lane beside the carriers, so nothing is given up -- what is given up
     * is spending two and a half minutes on it before anything else starts.
     */
    val engineFailedHere: Boolean = false,
    val allowIpv6: Boolean = true,
    /** Optional pre-flight ISP fingerprint used solely to reorder rungs and pick a working ECH DNS. */
    val preFlight: NetworkPreFlightHint? = null,
    /** False when `psiphon_server_entries.txt` is missing from this build. */
    val psiphonAvailable: Boolean = true,
    /** True when the user deployed/selected a Cloudflare Worker and Xray is present. */
    val hasWorker: Boolean = false,
    /** True when an existing Aether identity exists on disk (required when Aether is hop 2). */
    val hasAetherIdentity: Boolean = false,
    /** True when the user configured Exit Chain subscription/manual nodes. */
    val hasExitChainNodes: Boolean = false,
)

/**
 * The order Automatic tries things in.
 *
 * Everything at once, from the tap. 1.6.0 went one step at a time -- Aether,
 * then the carriers, then Aether again -- and a log from Iran showed where that
 * leads: Aether spent its minute on the one framing that network did not
 * carry, Psiphon started a minute late with no tactics yet, and the user
 * stopped it at two. So Aether races in both framings beside Psiphon, Tor joins
 * shortly after, and the first route that carries traffic wins.
 *
 * Except where Aether has already worked: there the engine goes first, on the
 * interface directly, which is the fastest and most direct session this app
 * has. It comes back to the race if it does not connect.
 *
 * Whatever worked on a network goes first next time on that network. That is
 * what makes the second connect quick, and it is only a starting point -- the
 * rest of the plan is still behind it.
 *
 * No chains. A chain gets out exactly when its first hop does, so it can never
 * connect where that carrier on its own would not -- trying one only adds time.
 */
object AutoPlanner {
    /** The engine on its own where there is nothing to race it against: one quick search. */
    const val ENGINE_QUICK_MS = 60_000L

    /**
     * A short first attempt at the route that worked before. Deep discovery
     * belongs in the later rung, so stale success cannot delay other carriers.
     */
    const val ENGINE_REMEMBERED_MS = 30_000L

    /** The engine on its own as the last thing left: its full searches, one per framing. */
    const val ENGINE_DEEP_MS = 300_000L

    /** How long Tor waits for the lanes ahead of it before it joins them. */
    const val SECOND_LANE_AFTER_MS = 15_000L

    /**
     * The least time one round of a lane may take before it goes round again.
     *
     * A round that fails in seconds is a network refusing every route in it
     * at once, or an engine whose registration is on hold. Going straight
     * round again would spin; waiting out the rest of a minute gives the
     * network, or the hold, the chance to change.
     */
    const val LANE_ROUND_FLOOR_MS = 60_000L

    /**
     * How long a lane waits before going round again, after a round that took
     * [tookMs] and was the [fastRounds]th in a row to finish inside
     * [LANE_ROUND_FLOOR_MS].
     *
     * Nothing after a round that used its routes' time. After one that failed
     * in seconds, the rest of a minute -- doubling each time it happens again,
     * up to eight minutes, so a lane that can only fail fast neither spins nor
     * fills the diagnostics log with one refusal over and over.
     */
    fun pauseAfterRound(tookMs: Long, fastRounds: Int): Long {
        if (fastRounds <= 0) return 0L
        val floor = LANE_ROUND_FLOOR_MS shl (fastRounds - 1).coerceIn(0, 3)
        return (floor - tookMs).coerceAtLeast(0L)
    }

    /**
     * Whether [route] keeps trying for as long as the search lasts, rather
     * than for a window of its own.
     *
     * Psiphon. tunnel-core races its own protocols and servers, and what it
     * learns while it does -- tactics, fresh server lists, which dials got
     * furthest -- goes when it is stopped, so starting it again is worse than
     * leaving it running. It used to be given one window of five and a half
     * minutes and then left idle while the engine's lane ran on for as long
     * again, while the Psiphon a user picks by hand is waited for eight times
     * over.
     */
    fun holdsForTheSearch(route: AutoRoute): Boolean = route == AutoRoute.PSIPHON

    /**
     * How long [route] may run when it starts with [remainingMs] of the search
     * left.
     *
     * Its own budget, or for a route that holds, the rest of the search -- but
     * never less than its own budget. A window cut short is how a carrier that
     * was about to connect gets thrown away.
     */
    fun windowMs(route: AutoRoute, remainingMs: Long): Long =
        if (holdsForTheSearch(route)) maxOf(budgetMs(route), remainingMs) else budgetMs(route)

    /**
     * Whether a lane that has been round once may start [route] again with
     * [remainingMs] of the search left.
     *
     * The first time round every route has its turn, as it always did. After
     * that, only one that can finish in time: the end of the search is what
     * the person waiting was promised.
     */
    fun fitsAgain(route: AutoRoute, remainingMs: Long): Boolean = budgetMs(route) <= remainingMs

    /**
     * Whether another pass can *finish* inside what this search is allowed.
     *
     * Not whether the ceiling has already been passed, which is the question
     * that looks equivalent and is not: the longest pass this plan can make is
     * under the ceiling by itself, so that test never fires and a second full
     * pass runs to its own end. The search then takes twice what it was
     * allowed, which is the thing the ceiling exists to prevent.
     *
     * A pass that failed quickly does leave room, and gets one -- every route
     * refusing in seconds is a different situation from every route using its
     * whole window, and only one of them is worth trying again.
     */
    fun hasRoomForAnotherPass(spentMs: Long, passMs: Long, ceilingMs: Long): Boolean =
        spentMs + passMs <= ceilingMs

    /**
     * The longest one pass of [plan] can take.
     *
     * Lanes run beside each other, so a pass lasts as long as its slowest lane
     * and not as long as all of them added up. Computed rather than written
     * down, because a number written down drifts the moment a rung is added and
     * the thing it guards is how long a person is asked to wait.
     */
    fun longestPassMs(remembered: AutoRoute?, options: AutoOptions): Long =
        plan(remembered, options).sumOf { step ->
            when (step) {
                is AutoStep.Engine -> step.budgetMs
                is AutoStep.Race -> step.lanes.maxOfOrNull { lane ->
                    lane.startAfterMs + lane.routes.sumOf { budgetMs(it) }
                } ?: 0L
                is AutoStep.DirectExitChain -> step.budgetMs
            }
        }

    fun mixedChainRoutes(options: AutoOptions): List<AutoRoute> {
        if (!options.wholeDevice || !options.chainAvailable) return emptyList()
        return buildList {
            if (options.psiphonAvailable) add(AutoRoute.CHAIN_AETHER_PSIPHON)
            if (options.psiphonAvailable && options.hasAetherIdentity) add(AutoRoute.CHAIN_PSIPHON_AETHER)
            add(AutoRoute.CHAIN_AETHER_TOR)
            if (options.psiphonAvailable) add(AutoRoute.CHAIN_PSIPHON_TOR)
            if (options.psiphonAvailable && options.transportsAvailable) add(AutoRoute.CHAIN_TOR_PSIPHON)
            if (options.transportsAvailable && options.hasAetherIdentity) add(AutoRoute.CHAIN_TOR_AETHER)
        }
    }

    fun plan(remembered: AutoRoute?, options: AutoOptions): List<AutoStep> {
        val offered = offeredRoutes(options)
        val known = remembered?.plannedAs?.takeIf { it in offered }
        val aetherLikely = !options.engineFailedHere &&
            (known == AutoRoute.AETHER || (known == null && options.engineWorkedBefore))

        if (!options.wholeDevice || !options.chainAvailable) {
            return listOfNotNull(
                AutoStep.Engine(if (aetherLikely) ENGINE_REMEMBERED_MS else ENGINE_QUICK_MS, deep = false),
                AutoStep.Engine(ENGINE_DEEP_MS, deep = true).takeIf { options.engineCanSearchDeeper },
            )
        }

        val aether = aetherLane(options, remembered)
        val tor = offered.filter { it.carrier == Carrier.TOR && !it.isChain }
        val psiphon = if (options.psiphonAvailable) listOf(AutoRoute.PSIPHON) else emptyList()
        val worker = if (options.hasWorker) listOf(AutoRoute.WORKER) else emptyList()
        val mixed = mixedChainRoutes(options)

        val soloRace = if (known?.carrier == Carrier.TOR && !known.isChain) {
            AutoStep.Race(
                listOfNotNull(
                    Lane(listOf(known) + tor.filter { it != known }, 0L),
                    Lane(aether, 0L),
                    worker.takeIf { it.isNotEmpty() }?.let { Lane(it, 0L) },
                    psiphon.takeIf { it.isNotEmpty() }?.let { Lane(it, SECOND_LANE_AFTER_MS) },
                ),
            )
        } else {
            AutoStep.Race(
                listOf(
                    Lane(aether, 0L),
                    Lane(worker, 0L),
                    Lane(psiphon, 0L),
                    Lane(tor, SECOND_LANE_AFTER_MS),
                ).filter { it.routes.isNotEmpty() },
            )
        }

        return buildList {
            if (known == AutoRoute.EXIT_CHAIN_DIRECT && options.hasExitChainNodes) {
                add(AutoStep.DirectExitChain(budgetMs(AutoRoute.EXIT_CHAIN_DIRECT)))
            } else if (known != null && known.isChain && known in mixed) {
                add(AutoStep.Race(listOf(Lane(listOf(known), 0L))))
            } else if (aetherLikely) {
                add(AutoStep.Engine(ENGINE_REMEMBERED_MS, deep = false))
            }
            add(soloRace)
            val remainingMixed = if (known != null && known.isChain) mixed.filterNot { it == known } else mixed
            if (remainingMixed.isNotEmpty()) {
                add(AutoStep.Race(listOf(Lane(remainingMixed, 0L))))
            }
            if (options.hasExitChainNodes && known != AutoRoute.EXIT_CHAIN_DIRECT) {
                add(AutoStep.DirectExitChain(budgetMs(AutoRoute.EXIT_CHAIN_DIRECT)))
            }
        }
    }

    /**
     * The order to try the MASQUE framings in, and the only place that decides.
     *
     * There were three answers to this and they disagreed: the race preferred
     * H3 on Wi-Fi and H2 on mobile data, the retry ladder always went H2 first,
     * and the endpoint scanner did too. Three rules that can drift is worse than
     * any one of them being wrong, because nothing ever notices -- a user gets a
     * different order depending on which part of the app is asking, and the one
     * that connects for them may be the one their path never reaches.
     *
     * The rule: whatever connected here last goes first, because it is evidence
     * and the rest is inference. With nothing proven, H2 leads on every network;
     * filtered operators may drop UDP even while ordinary HTTPS is reachable.
     *
     * `provenFraming` is per network. A framing proven on another network says
     * nothing about this one, and treating it as evidence is how a phone that
     * connected at home opens every session on mobile data with the wrong guess.
     */
    fun framingOrder(provenFraming: String?): List<String> =
        if (provenFraming == "h3") listOf("h3", "h2") else listOf("h2", "h3")

    fun aetherLane(options: AutoOptions, remembered: AutoRoute? = null): List<AutoRoute> {
        val h3First =
            framingOrder(options.provenFraming).first() == "h3"
        // Nested MASQUE last, always. It is the slowest thing the engine can
        // do -- an outer tunnel plus up to six inner handshakes through it --
        // and on most networks one of the framings above gets out first. But it
        // is in the lane rather than only in the picker, because the network it
        // is for is one where every single-hop lane above has already failed,
        // and nobody reaches into Advanced to find it.
        // Plain first, in the order this network suggests; then the same two
        // framings carrying the tactic that framing has; then one deep search;
        // then the nested tunnel. Each rung changes one thing, so whatever
        // answers says which thing mattered.
        val plain = if (h3First) {
            listOf(AutoRoute.AETHER_H3_QUICK, AutoRoute.AETHER_H2_QUICK)
        } else {
            listOf(AutoRoute.AETHER_H2_QUICK, AutoRoute.AETHER_H3_QUICK)
        }
        val tactics = if (h3First) {
            listOf(AutoRoute.AETHER_H3_ECH, AutoRoute.AETHER_H2_ECH, AutoRoute.AETHER_H2_FRAGMENT)
        } else {
            listOf(AutoRoute.AETHER_H2_FRAGMENT, AutoRoute.AETHER_H2_ECH, AutoRoute.AETHER_H3_ECH)
        }
        val recovery = listOf(
            AutoRoute.AETHER_H2_RECORDS,
            AutoRoute.AETHER_H2_HEADER_SPLIT,
            AutoRoute.AETHER_H2_CLEAN_SNI,
            AutoRoute.AETHER_H2_AGGRESSIVE,
            AutoRoute.AETHER_H2_COMPACT,
            AutoRoute.AETHER_H2_IPV4,
        ) + listOf(AutoRoute.AETHER_H2_IPV6).filter { options.allowIpv6 }
        val altProtocols = listOf(AutoRoute.AETHER_WG, AutoRoute.AETHER_WIW)
        val lane = if (options.engineCanSearchDeeper) {
            plain + listOf(AutoRoute.AETHER_H2_RECORDS) + tactics + recovery.drop(1) +
                altProtocols + listOf(AutoRoute.AETHER_WOM, AutoRoute.AETHER_H2_FULL, AutoRoute.AETHER_MIM)
        } else {
            listOf(AutoRoute.AETHER_AS_SET) + plain + tactics + recovery
        }
        val withPreFlight = reorderForPreFlight(
            lane = lane,
            hint = options.preFlight,
            rememberedIsH3 = remembered?.engineTransport == "h3",
        )
        return preferredFor(provenFirst(withPreFlight, remembered), options.lastEngineFailure)
    }

    /**
     * Reorders [lane] based on a pre-flight ISP fingerprint without ever
     * dropping a route. Real connection evidence ([provenFirst], [preferredFor])
     * runs after this and always takes precedence.
     */
    fun reorderForPreFlight(
        lane: List<AutoRoute>,
        hint: NetworkPreFlightHint?,
        rememberedIsH3: Boolean = false,
    ): List<AutoRoute> {
        if (hint == null) return lane
        var ordered = lane
        val evasions = hint.workingEvasions.toSet()

        if (hint.antiFragTrap && ("rec_hdr_split" in evasions || "split_5b" in evasions)) {
            val promoted = listOf(AutoRoute.AETHER_H2_HEADER_SPLIT, AutoRoute.AETHER_H2_CLEAN_SNI)
                .filter { it in ordered }
            if (promoted.isNotEmpty()) {
                ordered = promoted + ordered.filterNot { it in promoted }
            }
        } else if (hint.sniResetConfirmed && ("rec_split_2" in evasions || "rec_split_5" in evasions)) {
            val promoted = listOf(AutoRoute.AETHER_H2_CLEAN_SNI, AutoRoute.AETHER_H2_RECORDS)
                .filter { it in ordered }
            val quickIdx = ordered.indexOf(AutoRoute.AETHER_H2_QUICK)
            if (promoted.isNotEmpty() && quickIdx >= 0) {
                val without = ordered.filterNot { it in promoted }
                val insertAt = without.indexOf(AutoRoute.AETHER_H2_QUICK).coerceAtLeast(0)
                ordered = without.take(insertAt) + promoted + without.drop(insertAt)
            }
        }

        if (hint.quicBlocked && !rememberedIsH3) {
            val udpRoutes = setOf(
                AutoRoute.AETHER_H3_QUICK,
                AutoRoute.AETHER_H3_ECH,
                AutoRoute.AETHER_WG,
                AutoRoute.AETHER_WIW,
            )
            val h2Tactics = setOf(
                AutoRoute.AETHER_H2_QUICK,
                AutoRoute.AETHER_H2_HEADER_SPLIT,
                AutoRoute.AETHER_H2_CLEAN_SNI,
                AutoRoute.AETHER_H2_RECORDS,
                AutoRoute.AETHER_H2_FRAGMENT,
                AutoRoute.AETHER_H2_ECH,
                AutoRoute.AETHER_H2_AGGRESSIVE,
                AutoRoute.AETHER_H2_COMPACT,
                AutoRoute.AETHER_H2_IPV4,
            )
            val extractedUdp = ordered.filter { it in udpRoutes }
            if (extractedUdp.isNotEmpty()) {
                val withoutUdp = ordered.filterNot { it in udpRoutes }
                val lastH2Idx = withoutUdp.indexOfLast { it in h2Tactics }
                if (lastH2Idx >= 0) {
                    ordered = withoutUdp.take(lastH2Idx + 1) + extractedUdp + withoutUdp.drop(lastH2Idx + 1)
                }
            }
        } else if (!hint.quicBlocked && hint.sniResetConfirmed && !rememberedIsH3) {
            // UDP/QUIC is open while TCP SNI is reset: prefer QUIC/WG ahead of heavy TCP workarounds.
            val fastUdp = listOf(AutoRoute.AETHER_H3_QUICK, AutoRoute.AETHER_WG).filter { it in ordered }
            val heavyIdx = ordered.indexOf(AutoRoute.AETHER_H2_AGGRESSIVE)
            if (fastUdp.isNotEmpty() && heavyIdx >= 0) {
                val without = ordered.filterNot { it in fastUdp }
                val insertAt = without.indexOf(AutoRoute.AETHER_H2_AGGRESSIVE).coerceAtLeast(0)
                ordered = without.take(insertAt) + fastUdp + without.drop(insertAt)
            }
        }
        return ordered
    }

    /**
     * The user's engine settings as Automatic runs them.
     *
     * Two of them steer the engine by hand in a way that costs Automatic the
     * search it exists to make, and are set aside here:
     *
     * - a search deeper than balanced -- thorough, stealth, ironclad -- which
     *   no window in [budgetMs] fits, so it was cut off before it could answer;
     * - an endpoint pinned with fallback off, which left every Aether rung
     *   dialling one address on every network the phone went to.
     *
     * Everything else is left as set: the obfuscation profile, a tactic turned
     * on by hand, the resolvers. The screens still show the user's own choice,
     * and a carrier chosen by hand still runs it; this is only how a search
     * reads it.
     */
    fun automaticBase(base: String): String = runCatching {
        val json = JSONObject(base)
        json.put("advancedDiscovery", true)
        if (json.optString("scanMode", "balanced") !in AUTOMATIC_DEPTHS) {
            json.put("scanMode", "balanced")
        }
        if (json.has("peer")) json.put("peerFallback", true)
        json.toString()
    }.getOrDefault(base)

    /** The search depths the windows in [budgetMs] were sized for. */
    private val AUTOMATIC_DEPTHS = setOf("turbo", "balanced")

    /**
     * The lane with the route that got out on this network last time in front.
     *
     * Evidence rather than inference, like the framing order -- but the whole
     * route rather than its framing. On a network that answers only a split
     * ClientHello, leading with the framing alone meant leading with the plain
     * rung that network refuses, and reaching the one it takes two budgets
     * later, on every connect.
     */
    fun provenFirst(lane: List<AutoRoute>, remembered: AutoRoute?): List<AutoRoute> {
        if (remembered == null || remembered !in lane || lane.first() == remembered) return lane
        return listOf(remembered) + lane.filterNot { it == remembered }
    }

    /**
     * [base] on the framing, carrying the tactic, at the depth [route] asks for.
     *
     * [deep] searches as deep as the user chose; otherwise the engine's
     * quickest. A route that carries a tactic sets it; one that does not
     * leaves the user's own choice alone, so turning something on by hand is
     * still worth doing and is not quietly overridden on every rung. A route
     * with no framing of its own -- the user's fixed transport -- is [base]
     * as it stands.
     */
    fun engineConfig(
        base: String,
        route: AutoRoute,
        deep: Boolean,
        preFlight: NetworkPreFlightHint? = null,
    ): String {
        val transport = route.engineTransport ?: return base
        return runCatching {
            val json = JSONObject(base)
            val depth = if (deep) json.optString("scanMode", "balanced") else "turbo"
            json.put("transport", transport).put("scanMode", depth)
            json.put("fastConnect", !deep && !route.fullSearch)
            // Automatic shapes vary by rung; a manual preset or custom split stays as entered.
            if (json.optString("fragmentMode", "auto") == "auto") {
                json.put("helloShape", route.helloShape.orEmpty())
            }
            route.engineIpScan?.let { json.put("ipScan", it) }
            route.noizeProfile?.let { json.put("noize", it) }
            route.disableGrease?.let { json.put("disableGrease", it) }
            if (route.masqueSni != null && json.optString("masqueSni").isBlank()) {
                json.put("masqueSni", route.masqueSni)
            }
            route.fragmentTls?.let { json.put("fragmentTls", it) }
            route.encryptedHello?.let { enabled ->
                json.put("encryptedHello", enabled)
                if (enabled && json.optString("echDns").isBlank() && !preFlight?.bestEchDns.isNullOrBlank()) {
                    json.put("echDns", preFlight.bestEchDns)
                }
            }
            json.toString()
        }.getOrDefault(base)
    }

    /** The same recovery choices for proxy-only and device-wide sessions. */
    fun recoveryAttemptConfig(base: String, options: AutoOptions, remembered: AutoRoute?, attempt: Int): String {
        val lane = aetherLane(options, remembered)
        val route = lane[attempt.coerceAtLeast(0) % lane.size]
        return engineConfig(automaticBase(base), route, deep = route.fullSearch, preFlight = options.preFlight)
    }

    /**
     * The lane, reordered by what the last failure actually said.
     *
     * A gateway that demands an Encrypted Client Hello says so in the close it
     * sends -- TLS alert 121, which the engine now names rather than reporting
     * as a stop with no reason. Moving the rung that carries ECH to the front
     * is the whole point of having the reason: without it Automatic alternates
     * framings, and the one thing that would have worked sits fourth in a
     * queue with a seventy-five second budget in front of it.
     */
    fun preferredFor(lane: List<AutoRoute>, failure: String?): List<AutoRoute> {
        val wanted = when {
            failure == null -> return lane
            h2KeepaliveFailed(failure) -> AutoRoute.AETHER_H3_QUICK
            failure.contains("ECH", ignoreCase = true) ->
                if (lane.indexOf(AutoRoute.AETHER_H2_QUICK) < lane.indexOf(AutoRoute.AETHER_H3_QUICK)) AutoRoute.AETHER_H2_ECH else AutoRoute.AETHER_H3_ECH
            failure.contains("unrecognised name", ignoreCase = true) ||
                failure.contains("unrecognized name", ignoreCase = true) ->
                AutoRoute.AETHER_H2_FRAGMENT
            else -> return lane
        }
        if (!lane.contains(wanted) || lane.firstOrNull() == wanted) return lane
        return listOf(wanted) + lane.filterNot { it == wanted }
    }

    fun h2KeepaliveFailed(reason: String?) =
        reason?.contains("h2 keepalive", ignoreCase = true) == true

    /**
     * Every carrier route this phone could try, Tor's in the order worth trying them.
     *
     * Bridges the user was given first: handed out one at a time, they are the
     * only kind with a real chance where Tor is properly blocked. Then
     * snowflake, which survives a great deal; then the public obfs4 bridges,
     * which are the first a censor lists; then Tor with no bridge at all.
     */
    fun offeredRoutes(options: AutoOptions): List<AutoRoute> = buildList {
        add(AutoRoute.AETHER)
        if (!options.wholeDevice || !options.chainAvailable) return@buildList
        addAll(aetherLane(options))
        if (options.hasWorker) add(AutoRoute.WORKER)
        if (options.psiphonAvailable) add(AutoRoute.PSIPHON)
        if (options.transportsAvailable) {
            if (options.hasCustomBridges) add(AutoRoute.TOR_CUSTOM)
            add(AutoRoute.TOR_SNOWFLAKE)
            add(AutoRoute.TOR_OBFS4)
        }
        add(AutoRoute.TOR_DIRECT)
        addAll(mixedChainRoutes(options))
        if (options.hasExitChainNodes) add(AutoRoute.EXIT_CHAIN_DIRECT)
    }

    fun budgetMs(route: AutoRoute): Long = when (route) {
        AutoRoute.AETHER -> ENGINE_QUICK_MS
        AutoRoute.AETHER_H3_QUICK, AutoRoute.AETHER_H2_QUICK, AutoRoute.AETHER_H2_ECH -> 45_000L
        AutoRoute.AETHER_H2_HEADER_SPLIT -> 30_000L
        AutoRoute.AETHER_H2_FRAGMENT,
        AutoRoute.AETHER_H3_ECH,
        AutoRoute.AETHER_H2_RECORDS,
        AutoRoute.AETHER_H2_CLEAN_SNI, AutoRoute.AETHER_H2_AGGRESSIVE,
        AutoRoute.AETHER_H2_COMPACT, AutoRoute.AETHER_H2_IPV4, AutoRoute.AETHER_H2_IPV6,
        AutoRoute.AETHER_WG, AutoRoute.AETHER_WIW -> 20_000L
        AutoRoute.AETHER_WOM -> 25_000L
        AutoRoute.AETHER_MIM -> 90_000L
        AutoRoute.AETHER_H2_FULL -> 150_000L
        AutoRoute.AETHER_AS_SET -> 150_000L
        AutoRoute.WORKER -> 45_000L
        AutoRoute.PSIPHON -> 330_000L
        AutoRoute.TOR_CUSTOM, AutoRoute.TOR_SNOWFLAKE -> 120_000L
        AutoRoute.TOR_OBFS4 -> 100_000L
        AutoRoute.TOR_DIRECT -> 60_000L
        AutoRoute.CHAIN_AETHER_PSIPHON,
        AutoRoute.CHAIN_PSIPHON_AETHER,
        AutoRoute.CHAIN_AETHER_TOR,
        AutoRoute.CHAIN_PSIPHON_TOR,
        AutoRoute.CHAIN_TOR_PSIPHON,
        AutoRoute.CHAIN_TOR_AETHER -> 35_000L
        AutoRoute.EXIT_CHAIN_DIRECT -> 30_000L
    }
}

/**
 * Which route last carried traffic, per network.
 *
 * Stored as JSON in one preference: a handful of entries that are read on every
 * connect and written on every success, which is not worth a database.
 */
object RouteMemory {
    /** For a network that could not be told apart from any other. */
    const val ANY_NETWORK = "*"

    /** Enough for home, work and a few places in between. */
    const val MAX_NETWORKS = 32

    /**
     * Networks change what they block. A route that worked a fortnight ago is a
     * guess, and a guess that goes first costs its whole budget when it is wrong.
     */
    const val FORGET_AFTER_MS = 14L * 24 * 60 * 60 * 1_000

    /**
     * How long the engine is left out of the lead after it failed here.
     *
     * Shorter than [FORGET_AFTER_MS] by a long way, and deliberately so: this
     * is a negative, and a negative held for a fortnight would keep the fastest
     * path out of the lead on a network that came good the same afternoon. Six
     * hours is long enough to cover the session someone is actually having.
     */
    const val ENGINE_RETRY_AFTER_MS = 6L * 60 * 60 * 1_000

    /**
     * What is known about one network.
     *
     * [route] is null for a network where nothing has worked yet but the engine
     * has already been tried and failed -- which is a thing worth remembering
     * on its own, and the reason this is not simply a route.
     */
    data class Entry(val route: AutoRoute?, val atMs: Long, val engineFailedAtMs: Long = 0L)

    fun recall(stored: String?, network: String, nowMs: Long): AutoRoute? {
        val entry = decode(stored)[network] ?: return null
        return entry.route?.takeIf { nowMs - entry.atMs <= FORGET_AFTER_MS }
    }

    /** Whether the engine went first here recently and did not connect. */
    fun engineFailedRecently(stored: String?, network: String, nowMs: Long): Boolean {
        val entry = decode(stored)[network] ?: return false
        if (entry.engineFailedAtMs <= 0L) return false
        return nowMs - entry.engineFailedAtMs <= ENGINE_RETRY_AFTER_MS
    }

    /** [stored] with [route] recorded for [network], keeping the most recent networks. */
    fun remember(stored: String?, network: String, route: AutoRoute, nowMs: Long): String {
        val entries = decode(stored)
        val before = entries[network]
        // The engine winning is the answer to the engine having failed, so the
        // mark goes when it does. Another carrier winning says nothing about
        // the engine and leaves it alone.
        val engineFailedAt = if (route.plannedAs == AutoRoute.AETHER) {
            0L
        } else {
            before?.engineFailedAtMs ?: 0L
        }
        // The route itself, not what it is planned as. Which framing got out,
        // carrying which tactic, is what the next connect here has to repeat;
        // kept as "the engine", a network that answers only a split ClientHello
        // was greeted with an unsplit one on every connect after the first.
        return encode(entries + (network to Entry(route, nowMs, engineFailedAt)))
    }

    /** [stored] with the engine noted as having failed on [network] just now. */
    fun rememberEngineFailure(stored: String?, network: String, nowMs: Long): String {
        val entries = decode(stored)
        val before = entries[network]
        return encode(
            entries + (network to Entry(before?.route, before?.atMs ?: 0L, nowMs)),
        )
    }

    private fun encode(entries: Map<String, Entry>): String {
        val json = JSONObject()
        entries.entries
            // By whichever of the two is more recent, so a network known only
            // for a failure is not the first one evicted.
            .sortedByDescending { maxOf(it.value.atMs, it.value.engineFailedAtMs) }
            .take(MAX_NETWORKS)
            .forEach { (key, entry) ->
                val item = JSONObject().put("at", entry.atMs)
                entry.route?.let { item.put("route", it.wireName) }
                if (entry.engineFailedAtMs > 0L) item.put("engineFailedAt", entry.engineFailedAtMs)
                json.put(key, item)
            }
        return json.toString()
    }

    fun decode(stored: String?): Map<String, Entry> {
        if (stored.isNullOrBlank()) return emptyMap()
        return runCatching {
            val json = JSONObject(stored)
            json.keys().asSequence().mapNotNull { key ->
                val item = json.optJSONObject(key) ?: return@mapNotNull null
                // A route this build no longer knows is dropped rather than
                // guessed at; the next success writes a real one.
                val route = AutoRoute.fromWire(item.optString("route"))
                val engineFailedAt = item.optLong("engineFailedAt")
                // Neither half means anything: not an entry.
                if (route == null && engineFailedAt <= 0L) return@mapNotNull null
                key to Entry(route, item.optLong("at"), engineFailedAt)
            }.toMap()
        }.getOrDefault(emptyMap())
    }
}

/**
 * A name for the network the phone is on, stable across connects.
 *
 * Not the Wi-Fi name: reading it needs the location permission, and asking a
 * user for their location so that a VPN can connect faster is not a trade worth
 * offering. What the network hands out instead -- its gateway, its resolvers,
 * its search domain -- tells one network from another well enough, since a
 * wrong guess costs only a starting position.
 *
 * Hashed, so a diagnostics report that quotes the key does not also carry the
 * addresses of somebody's home network.
 */
object NetworkKey {
    /** A mobile network, by operator code: `cell:43211` is one operator, `cell:43235` another. */
    fun cellular(operator: String?): String =
        operator?.filter(Char::isDigit)?.takeIf { it.length in 5..6 }?.let { "cell:$it" } ?: "cell"

    fun local(kind: String, gateway: String?, dns: List<String>, domains: String?): String {
        val material = listOf(gateway.orEmpty(), dns.sorted().joinToString(","), domains.orEmpty())
        if (material.all(String::isEmpty)) return kind
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(material.joinToString("|").toByteArray())
        return kind + ":" + digest.take(6).joinToString("") { "%02x".format(it) }
    }

    /** True for a key [cellular] produced. */
    fun isCellular(key: String): Boolean = key == "cell" || key.startsWith("cell:")
}
