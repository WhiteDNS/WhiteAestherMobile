package com.whitedns.whiteaesther.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoPlannerTest {
    @Test fun h2KeepaliveFailureTriesH3BeforeTheRememberedH2Route() {
        val remembered = AutoRoute.AETHER_H2_QUICK
        val options = everything.copy(lastEngineFailure = "embedded tunnel exited: masque: h2 keepalive timeout")
        val lane = AutoPlanner.aetherLane(options, remembered)

        assertEquals(AutoRoute.AETHER_H3_QUICK, lane.first())
        assertTrue(remembered in lane)
    }

    private val everything = AutoOptions(
        wholeDevice = true,
        chainAvailable = true,
        transportsAvailable = true,
        hasCustomBridges = false,
        engineCanSearchDeeper = true,
    )

    /**
     * The lane varies the handshake, not only the framing.
     *
     * Every rung used to differ in framing or search depth. Depth buys a larger
     * share of an address pool, and since the engine started trying the endpoint
     * Cloudflare assigns before searching, that pool is rarely where the answer
     * is. What was never tried was the handshake -- and the settings that change
     * it sat in Advanced waiting for a user to guess, which is the decision
     * Automatic exists to take away.
     */
    @Test
    fun theEngineLaneTriesTacticsAndNotOnlyFramings() {
        val lane = AutoPlanner.aetherLane(everything)

        assertTrue(
            "no rung carries fragmentation: $lane",
            lane.any { it.fragmentTls == true },
        )
        assertTrue(
            "no rung carries ECH: $lane",
            lane.any { it.encryptedHello == true },
        )
        // Plain first: a network that needs nothing should not pay for a tactic.
        assertEquals(null, lane[0].fragmentTls)
        assertEquals(null, lane[0].encryptedHello)
        // And the nested tunnel stays last, being the slowest thing here.
        assertEquals(AutoRoute.AETHER_MIM, lane.last())
    }

    /**
     * A rung that carries no tactic leaves the user's own setting alone.
     *
     * Someone who turned fragmentation on by hand has said something, and a
     * planner that overwrote it on every rung would be answering a question
     * they had already answered.
     */
    @Test
    fun aRungWithoutATacticDoesNotOverrideTheUsersChoice() {
        val lane = AutoPlanner.aetherLane(everything)
        val plain = lane.first()
        assertEquals(null, plain.fragmentTls)
        assertEquals(null, plain.encryptedHello)
    }

    /**
     * A failure that names its own remedy moves that rung to the front.
     *
     * A gateway demanding an Encrypted Client Hello says so -- TLS alert 121,
     * which the engine now names instead of reporting a stop with no reason.
     * Without acting on it, the rung that would have worked sits fourth behind
     * three budgets.
     */
    @Test
    fun aGatewayAskingForEchIsAnsweredWithTheEchRung() {
        val blind = AutoPlanner.aetherLane(everything)
        assertTrue(blind.first() != AutoRoute.AETHER_H3_ECH)

        val told = AutoPlanner.aetherLane(
            everything.copy(
                lastEngineFailure =
                    "ech: the gateway requires an ECH configuration and refused the one sent",
            ),
        )
        assertEquals(AutoRoute.AETHER_H2_ECH, told.first())
        // Reordered, not rewritten: nothing is lost from the lane.
        assertEquals(blind.toSet(), told.toSet())
        assertEquals(blind.size, told.size)
    }

    /**
     * A failure that names nothing changes nothing.
     *
     * Guessing from a message is how a planner acquires rules nobody can
     * predict, so only the failures that name a remedy move anything.
     */
    @Test
    fun anOrdinaryFailureLeavesTheLaneAlone() {
        val plain = AutoPlanner.aetherLane(everything)
        val after = AutoPlanner.aetherLane(
            everything.copy(lastEngineFailure = "prober: no clean endpoint found"),
        )
        assertEquals(plain, after)
    }

    /**
     * Adding tactics did not make the worst case worse.
     *
     * A tactic rung is a different handshake, not a deeper search, so it is
     * priced like a quick one -- and it replaced a second full search rather
     * than being added beside it.
     */
    @Test
    fun additionalRecoveryRoutesFitWhileTheFirstChoicesFailFaster() {
        val total = AutoPlanner.aetherLane(everything).sumOf { AutoPlanner.budgetMs(it) }
        assertTrue("the lane grew to ${total / 1000}s", total + AutoPlanner.ENGINE_REMEMBERED_MS <= 900_000L)
        val firstChoices = AutoPlanner.aetherLane(everything).take(4).sumOf { AutoPlanner.budgetMs(it) }
        assertTrue("initial recovery choices take ${firstChoices / 1000}s", firstChoices <= 180_000L)
    }

    /**
     * One pass fits inside the ceiling the service holds the search to.
     *
     * The two numbers live apart -- the plan is here, the ceiling is in the
     * service -- and the failure if they drift is silent and bad: a pass cut in
     * half throws away a carrier that was about to connect. Psiphon's own
     * establish window alone is five and a half minutes.
     *
     * Kept as an assertion rather than a shared constant on purpose. The
     * service's ceiling is about a person waiting; this is about what a pass
     * costs. They should agree, and each should be able to say why it is what
     * it is.
     */
    @Test
    fun onePassFitsInsideTheSearchCeiling() {
        val ceiling = 15 * 60 * 1_000L
        val fixedTransport = everything.copy(engineCanSearchDeeper = false)
        for (options in listOf(everything, fixedTransport)) {
            for (remembered in listOf(null, AutoRoute.AETHER, AutoRoute.PSIPHON)) {
                val pass = AutoPlanner.longestPassMs(remembered, options)
                assertTrue(
                    "a pass remembering $remembered takes ${pass / 1000}s, " +
                        "which does not fit in ${ceiling / 1000}s",
                    pass <= ceiling,
                )
            }
        }
    }

    /**
     * A full pass leaves no room for a second one.
     *
     * The predicate that enforces this asks whether another pass would *finish*
     * inside the ceiling, not whether the ceiling has already been passed --
     * and the difference is the whole point. The longest pass is under the
     * ceiling by itself, so the second question never fires and two full passes
     * run: twenty-seven minutes, which is what this exists to prevent.
     *
     * Stated here as arithmetic rather than by driving the service, because the
     * service needs an Android runtime and this needs only the numbers.
     */
    @Test
    fun aFullPassLeavesNoRoomForASecond() {
        val ceiling = 15 * 60 * 1_000L
        val worst = listOf(null, AutoRoute.AETHER, AutoRoute.PSIPHON)
            .maxOf { AutoPlanner.longestPassMs(it, everything) }

        assertTrue("one pass must fit: ${worst / 1000}s", worst <= ceiling)
        assertTrue(
            "a second full pass fits inside ${ceiling / 1000}s, so the ceiling never bites",
            worst + worst > ceiling,
        )
    }

    /**
     * The rule the service applies, held to directly.
     *
     * Asking whether the ceiling has already been passed looks equivalent and
     * is not. The longest pass fits under the ceiling on its own, so that
     * question never fires and a second full pass runs -- twice what the search
     * was allowed. This is the difference, stated as the rule rather than as
     * arithmetic about it, so a version that asks the wrong question fails
     * here.
     */
    @Test
    fun anotherPassNeedsRoomToFinishNotJustRoomToStart() {
        val ceiling = 15 * 60 * 1_000L
        val pass = AutoPlanner.longestPassMs(null, everything)

        // A pass has just used its whole window. Nothing has "passed the
        // ceiling" -- and there is still no room, which is the point.
        assertTrue(pass < ceiling)
        assertFalse(AutoPlanner.hasRoomForAnotherPass(pass, pass, ceiling))

        // A pass that failed in seconds leaves room, and gets one.
        assertTrue(AutoPlanner.hasRoomForAnotherPass(30_000L, pass, ceiling))

        // Exactly filling it is still room; a millisecond over is not.
        assertTrue(AutoPlanner.hasRoomForAnotherPass(ceiling - pass, pass, ceiling))
        assertFalse(AutoPlanner.hasRoomForAnotherPass(ceiling - pass + 1, pass, ceiling))
    }

    /**
     * A pass that failed quickly does leave room for another.
     *
     * Which is the reason the ceiling is a wall clock rather than a pass count:
     * every route refusing in a few seconds is a different situation from every
     * route using its whole window, and only one of them is worth a retry.
     */
    @Test
    fun aQuickFailureStillEarnsASecondPass() {
        val ceiling = 15 * 60 * 1_000L
        val another = AutoPlanner.longestPassMs(null, everything)
        val spentFailingFast = 30_000L

        assertTrue(
            "a pass that failed in ${spentFailingFast / 1000}s should leave room",
            spentFailingFast + another <= ceiling,
        )
    }

    /**
     * A pass is as long as its slowest lane, not as long as all of them.
     *
     * The lanes run beside each other. Adding them up would price a pass at
     * something nobody ever waits, and a ceiling set from that number would
     * never bite.
     */
    @Test
    fun aPassIsAsLongAsItsSlowestLane() {
        val everythingAddedUp = AutoPlanner.plan(null, everything).sumOf { step ->
            when (step) {
                is AutoStep.Engine -> step.budgetMs
                is AutoStep.DirectExitChain -> step.budgetMs
                is AutoStep.Race -> step.lanes.sumOf { lane ->
                    lane.startAfterMs + lane.routes.sumOf { AutoPlanner.budgetMs(it) }
                }
            }
        }
        val slowestLane = AutoPlanner.longestPassMs(null, everything)
        assertTrue(
            "the pass was priced as the sum of its lanes",
            slowestLane < everythingAddedUp,
        )
    }

    /**
     * One rule decides the framing order, and the race obeys it.
     *
     * There were three answers to this and they disagreed: the race preferred
     * H3 on Wi-Fi, the retry ladder always went H2 first, and the scanner did
     * too. Three rules that can drift is worse than any one of them being
     * wrong, because nothing notices — a user gets a different order depending
     * on which part of the app is asking, and the framing that would have
     * connected may be the one their path never reaches.
     */
    @Test
    fun theRaceTakesItsFramingOrderFromTheOneRule() {
        for (mobile in listOf(false, true)) {
            for (proven in listOf(null, "h2", "h3")) {
                val expected = AutoPlanner.framingOrder(proven)
                val lane = AutoPlanner.aetherLane(
                    everything.copy(provenFraming = proven, onMobileData = mobile),
                )
                val actual = lane.mapNotNull { it.engineTransport }
                    .filter { it == "h2" || it == "h3" }
                    .distinct()
                assertEquals(
                    "proven=$proven mobile=$mobile",
                    expected,
                    actual,
                )
            }
        }
    }

    /**
     * Evidence beats inference, and the evidence is per network.
     *
     * What connected here last goes first. A framing proven on another network
     * is not evidence about this one — treating it as such is how a phone that
     * connected at home opens every session on mobile data with the wrong guess.
     */
    @Test
    fun whatConnectedHereLastLeadsWhateverTheNetworkIs() {
        assertEquals(listOf("h2", "h3"), AutoPlanner.framingOrder("h2"))
        assertEquals(listOf("h3", "h2"), AutoPlanner.framingOrder("h3"))
    }

    /**
     * With nothing proven, use HTTPS over TCP on both mobile and Wi-Fi.
     */
    @Test
    fun withNothingProvenH2LeadsOnEveryNetwork() {
        assertEquals(listOf("h2", "h3"), AutoPlanner.framingOrder(null))
        assertEquals(listOf("h2", "h3"), AutoPlanner.framingOrder(null))
    }

    /** Both framings are always offered, whichever leads. */
    @Test
    fun neitherFramingIsEverDropped() {
        for (mobile in listOf(false, true)) {
            for (proven in listOf(null, "h2", "h3", "wg", "")) {
                assertEquals(
                    "proven=$proven mobile=$mobile",
                    setOf("h2", "h3"),
                    AutoPlanner.framingOrder(proven).toSet(),
                )
            }
        }
    }

    @Test
    fun aNewPhoneRacesEverythingFromTheTap() {
        val plan = AutoPlanner.plan(null, everything)

        // One race, nothing before it: a cold Psiphon gets its whole window
        // from the moment the user taps, not a minute later.
        assertEquals(2, plan.size)
        val race = plan[0] as AutoStep.Race
        assertTrue(race.lanes[0].routes.all { it.racesEngine })
        assertEquals(0L, race.lanes[0].startAfterMs)
        assertEquals(listOf(AutoRoute.PSIPHON), race.lanes[1].routes)
        assertEquals(0L, race.lanes[1].startAfterMs)
        assertEquals(
            listOf(AutoRoute.TOR_SNOWFLAKE, AutoRoute.TOR_OBFS4, AutoRoute.TOR_DIRECT),
            race.lanes[2].routes,
        )
        assertEquals(AutoPlanner.SECOND_LANE_AFTER_MS, race.lanes[2].startAfterMs)
        val mixed = plan[1] as AutoStep.Race
        assertTrue(mixed.lanes.single().routes.all { it.isChain })
    }

    @Test
    fun nestedMasqueIsRacedLastRatherThanOnlyOffered() {
        // The network it is for is one where every single-hop lane has already
        // failed, and nobody opens Advanced to find it -- so being in the
        // picker alone would mean the people who need it never reach it. Last,
        // because it is the slowest thing the engine can do.
        listOf(everything, everything.copy(onMobileData = true)).forEach { options ->
            val lane = AutoPlanner.aetherLane(options)

            assertEquals(AutoRoute.AETHER_MIM, lane.last())
            assertEquals(1, lane.count { it == AutoRoute.AETHER_MIM })
        }

        // And it is a route Automatic knows about at all.
        assertTrue(AutoRoute.AETHER_MIM in AutoPlanner.offeredRoutes(everything))
    }

    @Test
    fun nestedMasqueGetsTimeForItsInnerHandshakes() {
        // An outer tunnel plus up to six inner handshakes through it. A budget
        // sized like a quick lane would cut it off mid-search every time.
        assertTrue(
            AutoPlanner.budgetMs(AutoRoute.AETHER_MIM) >=
                AutoPlanner.budgetMs(AutoRoute.AETHER_H3_QUICK) * 2,
        )
    }

    @Test
    fun theEngineStopsLeadingOnANetworkWhereItJustFailed() {
        val knownGood = everything.copy(engineWorkedBefore = true)
        // Connected somewhere once, so without this the engine leads every
        // session on every network for the life of the install.
        assertTrue(AutoPlanner.plan(null, knownGood).first() is AutoStep.Engine)

        val plan = AutoPlanner.plan(null, knownGood.copy(engineFailedHere = true))

        // Solo race leads immediately; mixed two-hop escalation follows.
        assertEquals(2, plan.size)
        val race = plan[0] as AutoStep.Race
        assertTrue(race.lanes[0].routes.all { it.racesEngine })
        assertTrue((plan[1] as AutoStep.Race).lanes.single().routes.all { it.isChain })
    }

    @Test
    fun aRememberedAetherAlsoStandsDownAfterAFreshFailure() {
        val options = everything.copy(engineFailedHere = true)

        // Remembered from before is still evidence, but it is older evidence
        // than the failure that just happened on this same network.
        val plan = AutoPlanner.plan(AutoRoute.AETHER, options)

        assertEquals(2, plan.size)
        assertTrue(plan[0] is AutoStep.Race)
        assertTrue((plan[1] as AutoStep.Race).lanes.single().routes.all { it.isChain })
    }

    @Test
    fun aetherRacesInBothFramingsQuickFirst() {
        // H2 starts on an unproven network, with H3 available for recovery.
        // Both framings plain first, then the tactic each framing has, then one
        // deep search, then the nested tunnel. The second pass at greater depth
        // became a pass at a different handshake: since the engine tries the
        // endpoint Cloudflare assigns before searching, depth is rarely where
        // the answer is and the handshake was never varied at all.
        assertEquals(
            listOf(
                AutoRoute.AETHER_H2_QUICK,
                AutoRoute.AETHER_H3_QUICK,
                AutoRoute.AETHER_H2_RECORDS,
                AutoRoute.AETHER_H2_FRAGMENT,
                AutoRoute.AETHER_H2_ECH,
                AutoRoute.AETHER_H3_ECH,
                AutoRoute.AETHER_H2_HEADER_SPLIT,
                AutoRoute.AETHER_H2_CLEAN_SNI,
                AutoRoute.AETHER_H2_AGGRESSIVE,
                AutoRoute.AETHER_H2_COMPACT,
                AutoRoute.AETHER_H2_IPV4,
                AutoRoute.AETHER_H2_IPV6,
                AutoRoute.AETHER_WG,
                AutoRoute.AETHER_WIW,
                AutoRoute.AETHER_WOM,
                AutoRoute.AETHER_H2_FULL,
                AutoRoute.AETHER_MIM,
            ),
            AutoPlanner.aetherLane(everything),
        )
    }

    @Test
    fun onMobileDataH2GoesFirst() {
        assertEquals(
            AutoRoute.AETHER_H2_QUICK,
            AutoPlanner.aetherLane(everything.copy(onMobileData = true)).first(),
        )
    }

    @Test
    fun theFramingThatConnectedLastGoesFirstWherever() {
        assertEquals(
            AutoRoute.AETHER_H2_QUICK,
            AutoPlanner.aetherLane(everything.copy(provenFraming = "h2")).first(),
        )
        assertEquals(
            AutoRoute.AETHER_H3_QUICK,
            AutoPlanner.aetherLane(everything.copy(provenFraming = "h3", onMobileData = true)).first(),
        )
    }

    /**
     * A transport the user fixed leads the engine's lane without being all of it.
     *
     * It used to be the whole lane, so on a network that blocks WireGuard a
     * user who had once chosen it raced an engine that could only fail.
     */
    @Test
    fun aFixedTransportLeadsTheLaneWithoutBeingAllOfIt() {
        val lane = AutoPlanner.aetherLane(everything.copy(engineCanSearchDeeper = false))

        assertEquals(AutoRoute.AETHER_AS_SET, lane.first())
        for (framing in listOf("h2", "h3")) {
            assertTrue("no $framing rung behind it: $lane", lane.any { it.engineTransport == framing })
        }
        assertTrue("no split ClientHello behind it: $lane", lane.any { it.fragmentTls == true })
        assertTrue("no ECH behind it: $lane", lane.any { it.encryptedHello == true })
    }

    /**
     * The user's settings, as Automatic reads them.
     *
     * A depth deeper than balanced fits no window a rung is given, so it was a
     * search cut off before it could answer; a pin with fallback off left every
     * rung dialling one address wherever the phone went.
     */
    @Test
    fun automaticDoesNotInheritAHandTunedSearch() {
        for (slow in listOf("thorough", "stealth", "ironclad")) {
            val read = org.json.JSONObject(AutoPlanner.automaticBase("""{"scanMode":"$slow"}"""))
            assertEquals("balanced", read.getString("scanMode"))
        }
        for (fits in listOf("turbo", "balanced")) {
            val read = org.json.JSONObject(AutoPlanner.automaticBase("""{"scanMode":"$fits"}"""))
            assertEquals(fits, read.getString("scanMode"))
        }

        val pinned = org.json.JSONObject(
            AutoPlanner.automaticBase("""{"peer":"162.159.198.1:443","peerFallback":false}"""),
        )
        assertTrue(pinned.getBoolean("peerFallback"))
        assertEquals("162.159.198.1:443", pinned.getString("peer"))
    }

    /** Everything else the user set is left as they set it. */
    @Test
    fun automaticKeepsTheRestOfTheUsersSettings() {
        val base = """{"scanMode":"balanced","noize":"gfw","fragmentTls":true,"dnsServers":"9.9.9.9"}"""
        val read = org.json.JSONObject(AutoPlanner.automaticBase(base))

        assertEquals("gfw", read.getString("noize"))
        assertTrue(read.getBoolean("fragmentTls"))
        assertEquals("9.9.9.9", read.getString("dnsServers"))
        // Nothing pinned, so nothing to fall back from.
        assertFalse(read.has("peerFallback"))
    }

    @Test
    fun whereAetherWorkedTheDirectEngineGoesFirstThenTheRace() {
        val plan = AutoPlanner.plan(AutoRoute.AETHER, everything)

        assertEquals(AutoStep.Engine(AutoPlanner.ENGINE_REMEMBERED_MS, deep = false), plan[0])
        assertTrue(plan[1] is AutoStep.Race)
        assertTrue(plan[2] is AutoStep.Race)
        assertEquals(3, plan.size)
    }

    @Test
    fun anEngineThatHasConnectedOnThisPhoneGoesFirstOnANewNetwork() {
        val options = everything.copy(engineWorkedBefore = true)

        assertTrue(AutoPlanner.plan(null, options)[0] is AutoStep.Engine)
        // What this network is remembered for still decides (solo race + mixed escalation).
        assertEquals(2, AutoPlanner.plan(AutoRoute.PSIPHON, options).size)
    }

    @Test
    fun anyAetherWinSendsTheNextConnectDownTheDirectPath() {
        AutoRoute.entries.filter { it.racesEngine }.forEach { route ->
            assertEquals(AutoRoute.AETHER, route.plannedAs)
            val plan = AutoPlanner.plan(route, everything)
            assertEquals(
                "a win by $route should lead with the direct engine",
                AutoStep.Engine(AutoPlanner.ENGINE_REMEMBERED_MS, deep = false),
                plan[0],
            )
        }
    }

    /**
     * What got out is remembered as it was, not as "the engine".
     *
     * Kept as the engine, a network that answers only a split ClientHello led
     * every later connect with an unsplit one: the direct path spent its whole
     * budget failing, and the race behind it began again from the plain rungs
     * and reached fragmentation two budgets in.
     */
    @Test
    fun aTacticThatGotOutLeadsTheLaneNextTime() {
        for (tactic in listOf(AutoRoute.AETHER_H2_FRAGMENT, AutoRoute.AETHER_H3_ECH, AutoRoute.AETHER_MIM)) {
            val stored = RouteMemory.remember(null, "cell:43211", tactic, 1L)
            val remembered = RouteMemory.recall(stored, "cell:43211", 2L)
            assertEquals(tactic, remembered)

            // The engine failed first here since, so this is the race alone.
            val plan = AutoPlanner.plan(remembered, everything.copy(engineFailedHere = true))
            val race = plan.first() as AutoStep.Race
            assertEquals(tactic, race.lanes[0].routes.first())
            // Moved, not added: every other rung is still behind it.
            assertEquals(AutoPlanner.aetherLane(everything).toSet(), race.lanes[0].routes.toSet())
        }
    }

    /** The direct engine is handed what the remembered route carried. */
    @Test
    fun theDirectEngineRepeatsTheRememberedTactic() {
        val base = """{"transport":"auto","scanMode":"balanced","fragmentTls":false,"encryptedHello":false}"""

        val split = org.json.JSONObject(AutoPlanner.engineConfig(base, AutoRoute.AETHER_H2_FRAGMENT, deep = true))
        assertEquals("h2", split.getString("transport"))
        assertTrue(split.getBoolean("fragmentTls"))
        // At the user's depth: it is already known to work here.
        assertEquals("balanced", split.getString("scanMode"))

        val hidden = org.json.JSONObject(AutoPlanner.engineConfig(base, AutoRoute.AETHER_H3_ECH, deep = true))
        assertEquals("h3", hidden.getString("transport"))
        assertTrue(hidden.getBoolean("encryptedHello"))

        val nested = org.json.JSONObject(AutoPlanner.engineConfig(base, AutoRoute.AETHER_MIM, deep = true))
        assertEquals("mim", nested.getString("transport"))
    }

    /**
     * What an engine ran with names the route that describes it, and back.
     *
     * The service names a win by the configuration that carried it, so the
     * two have to agree for every rung the race can run -- or a win is
     * remembered as a route that would not repeat it.
     */
    @Test
    fun everyRungIsNamedByWhatItRanWith() {
        val base = """{"transport":"auto","scanMode":"balanced","fragmentTls":false,"encryptedHello":false}"""
        AutoRoute.entries.filter { it.racesEngine && it.engineTransport != null }.forEach { route ->
            val ran = AutoPlanner.engineConfig(base, route, deep = route.fullSearch)
            assertEquals(route, AutoRoute.ofEngineConfig(ran))
        }
    }

    /**
     * A tactic the user turned on by hand is the one that got out.
     *
     * A rung that carries no tactic leaves the user's own in place, so the
     * plain H2 rung ran split. Naming it by the configuration is what makes
     * the next connect split too.
     */
    @Test
    fun aTacticSetByHandIsRememberedAsTheTacticThatWorked() {
        val base = """{"transport":"auto","scanMode":"balanced","fragmentTls":true}"""
        val ran = AutoPlanner.engineConfig(base, AutoRoute.AETHER_H2_QUICK, deep = false)

        assertEquals(AutoRoute.AETHER_H2_FRAGMENT, AutoRoute.ofEngineConfig(ran))
    }

    @Test
    fun aTransportTheUserFixedIsRememberedAsTheirs() {
        for (fixed in listOf("wg", "wiw")) {
            assertEquals(
                AutoRoute.AETHER_AS_SET,
                AutoRoute.ofEngineConfig("""{"transport":"$fixed","scanMode":"balanced"}"""),
            )
        }
        // And it is handed back as it stands.
        val base = """{"transport":"wg","scanMode":"balanced"}"""
        assertEquals(base, AutoPlanner.engineConfig(base, AutoRoute.AETHER_AS_SET, deep = true))
    }

    @Test
    fun aRememberedTorRouteLeadsAndPsiphonJoinsLater() {
        val race = AutoPlanner.plan(AutoRoute.TOR_OBFS4, everything)[0] as AutoStep.Race

        assertEquals(
            listOf(AutoRoute.TOR_OBFS4, AutoRoute.TOR_SNOWFLAKE, AutoRoute.TOR_DIRECT),
            race.lanes[0].routes,
        )
        assertEquals(listOf(AutoRoute.PSIPHON), race.lanes[2].routes)
        assertEquals(AutoPlanner.SECOND_LANE_AFTER_MS, race.lanes[2].startAfterMs)
    }

    @Test
    fun bridgesTheUserWasGivenComeBeforeAnyPublicOne() {
        val race = AutoPlanner.plan(null, everything.copy(hasCustomBridges = true))[0] as AutoStep.Race

        assertEquals(AutoRoute.TOR_CUSTOM, race.lanes[2].routes.first())
    }

    @Test
    fun withoutTheTransportsTorCanOnlyGoDirect() {
        val race = AutoPlanner.plan(
            null,
            everything.copy(transportsAvailable = false, hasCustomBridges = true),
        )[0] as AutoStep.Race

        assertEquals(listOf(AutoRoute.TOR_DIRECT), race.lanes[2].routes)
    }

    @Test
    fun proxyOnlyCanOnlyRunTheEngineDirectly() {
        val options = everything.copy(wholeDevice = false)

        assertEquals(listOf(AutoRoute.AETHER), AutoPlanner.offeredRoutes(options))
        assertTrue(AutoPlanner.plan(null, options).all { it is AutoStep.Engine })
    }

    @Test
    fun withoutTheChainLibraryOnlyTheEngineCanRun() {
        val options = everything.copy(chainAvailable = false)

        assertTrue(AutoPlanner.plan(AutoRoute.PSIPHON, options).all { it is AutoStep.Engine })
    }

    @Test
    fun aRememberedRouteThatIsNoLongerOfferedIsForgotten() {
        // Bridges since deleted: remembering them would lead with a route that
        // cannot start.
        assertEquals(
            AutoPlanner.plan(null, everything),
            AutoPlanner.plan(AutoRoute.TOR_CUSTOM, everything),
        )
    }

    @Test
    fun theDirectEngineIsNeverRacedAndNoCarrierRunsTwiceAtOnce() {
        everyPlan { plan ->
            plan.filterIsInstance<AutoStep.Race>().forEach { race ->
                assertTrue(race.lanes.none { AutoRoute.AETHER in it.routes })
                val laneCarriers = race.lanes.map { lane ->
                    lane.routes.flatMap { route -> listOfNotNull(route.carrier, route.secondCarrier) }.toSet()
                }
                // One engine, one tor, one Psiphon: lanes run side by side, so
                // no two lanes may touch the same carrier at once. Solo lanes
                // own exactly one carrier; mixed-chain escalation runs in a
                // single sequential lane.
                val soloLanes = race.lanes.filter { lane -> lane.routes.none { it.isChain } }
                val chainLanes = race.lanes.filter { lane -> lane.routes.any { it.isChain } }
                assertTrue(soloLanes.all { lane -> lane.routes.map { it.carrier }.toSet().size == 1 })
                assertTrue(chainLanes.size <= 1)
                val allCarriers = laneCarriers.flatten()
                assertEquals(allCarriers.size, allCarriers.toSet().size)
            }
        }
    }

    @Test
    fun twoDirectEngineStepsFollowEachOtherOnlyWhereNothingCanRace() {
        everyPlan { plan ->
            plan.zipWithNext()
                .filter { (a, b) -> a is AutoStep.Engine && b is AutoStep.Engine }
                .forEach { (a, b) ->
                    assertFalse((a as AutoStep.Engine).deep)
                    assertTrue((b as AutoStep.Engine).deep)
                    assertTrue(plan.none { it is AutoStep.Race })
                }
        }
    }

    @Test
    fun budgetsCoverTheEnginesOwnSearches() {
        // Its own deadlines: 45 s quick, 120 s balanced, before registration
        // and the connect after. 1.6.0 cut a 300 s thorough search off at
        // 180 s, so its last step could never find anything.
        assertTrue(AutoPlanner.budgetMs(AutoRoute.AETHER_H3_QUICK) >= 12_000L + 30_000L)
        assertTrue(AutoPlanner.budgetMs(AutoRoute.AETHER_H2_FULL) >= 150_000L)
        assertTrue(AutoPlanner.ENGINE_REMEMBERED_MS <= 30_000L)
        // tunnel-core's own window, which a cold Psiphon needs.
        assertTrue(AutoPlanner.budgetMs(AutoRoute.PSIPHON) >= 300_000L)
        AutoRoute.entries.forEach { assertTrue(AutoPlanner.budgetMs(it) > 0) }
    }

    @Test
    fun everyPlanTriesSomething() {
        everyPlan { plan -> assertTrue(plan.isNotEmpty()) }
    }

    /**
     * Psiphon holds for as long as the search does.
     *
     * It used to get one window of five and a half minutes and then sit idle
     * while the engine's lane ran on for as long again -- while the Psiphon a
     * user picks by hand was waited on eight times over, and connected on
     * networks where Automatic had given up.
     */
    @Test
    fun psiphonKeepsTryingForAsLongAsTheSearchDoes() {
        val ceiling = 15 * 60 * 1_000L

        assertEquals(ceiling, AutoPlanner.windowMs(AutoRoute.PSIPHON, ceiling))
        // Never less than its own window, however late it starts.
        assertEquals(
            AutoPlanner.budgetMs(AutoRoute.PSIPHON),
            AutoPlanner.windowMs(AutoRoute.PSIPHON, 60_000L),
        )
    }

    @Test
    fun everyOtherRouteKeepsItsOwnWindow() {
        AutoRoute.entries.filter { it != AutoRoute.PSIPHON }.forEach { route ->
            assertFalse(AutoPlanner.holdsForTheSearch(route))
            assertEquals(AutoPlanner.budgetMs(route), AutoPlanner.windowMs(route, 15 * 60 * 1_000L))
        }
    }

    /**
     * A lane goes round again only with a route that can finish.
     *
     * The end of the search is what the person waiting was promised, and a
     * route started too close to it is a route that will be cut short.
     */
    @Test
    fun aRouteIsStartedAgainOnlyIfItCanFinish() {
        val quick = AutoRoute.AETHER_H2_QUICK

        assertTrue(AutoPlanner.fitsAgain(quick, AutoPlanner.budgetMs(quick)))
        assertFalse(AutoPlanner.fitsAgain(quick, AutoPlanner.budgetMs(quick) - 1))
    }

    /**
     * One round of the engine's lane leaves time in the search for more of it.
     *
     * That time used to be spent waiting for the slowest lane, after which the
     * search said nothing had worked.
     */
    @Test
    fun aRoundOfTheEngineLaneLeavesRoomToGoRoundAgain() {
        val ceiling = 15 * 60 * 1_000L
        val lane = AutoPlanner.aetherLane(everything)
        val left = ceiling - lane.sumOf { AutoPlanner.budgetMs(it) }

        assertTrue(lane.any { AutoPlanner.fitsAgain(it, left) })
    }

    /** A round that used its routes' time goes straight round again. */
    @Test
    fun aRoundThatTriedGoesRoundAgainAtOnce() {
        assertEquals(0L, AutoPlanner.pauseAfterRound(400_000L, fastRounds = 0))
    }

    /**
     * A round that fails in seconds does not go straight round again.
     *
     * A registration on hold fails every engine rung at once, and a lane that
     * spun on it would fill the diagnostics log with the same refusal. It
     * waits out the rest of a minute, and longer each time it happens again.
     */
    @Test
    fun aLaneThatFailsFastBacksOff() {
        assertEquals(55_000L, AutoPlanner.pauseAfterRound(5_000L, fastRounds = 1))
        assertEquals(115_000L, AutoPlanner.pauseAfterRound(5_000L, fastRounds = 2))
        assertEquals(235_000L, AutoPlanner.pauseAfterRound(5_000L, fastRounds = 3))
        // And stops growing, so a network that comes good is still looked at.
        assertEquals(
            AutoPlanner.pauseAfterRound(0L, fastRounds = 4),
            AutoPlanner.pauseAfterRound(0L, fastRounds = 40),
        )
    }

    private fun everyPlan(check: (List<AutoStep>) -> Unit) {
        val flags = listOf(true, false)
        for (wholeDevice in flags) for (chain in flags) for (transports in flags)
            for (bridges in flags) for (deeper in flags) for (worked in flags)
                for (mobile in flags) for (proven in listOf(null, "h2", "h3")) {
                    val options = AutoOptions(wholeDevice, chain, transports, bridges, deeper, worked, proven, mobile)
                    (AutoRoute.entries + listOf(null)).forEach { remembered ->
                        check(AutoPlanner.plan(remembered, options))
                    }
                }
    }
    @Test
    fun recoveryProfilesAreRememberedAndDoNotContaminateTheNextRung() {
        val base = """{"transport":"auto","ipScan":"both","scanMode":"balanced"}"""
        for (route in listOf(AutoRoute.AETHER_H2_RECORDS, AutoRoute.AETHER_H2_COMPACT)) {
            val configured = AutoPlanner.engineConfig(base, route, deep = false)
            assertEquals(route, AutoRoute.ofEngineConfig(configured))
            val shaped = org.json.JSONObject(configured)
            assertTrue(shaped.getBoolean("fragmentTls"))
            assertTrue(shaped.getBoolean("fastConnect"))
            val plain = org.json.JSONObject(AutoPlanner.engineConfig(configured, AutoRoute.AETHER_H2_QUICK, deep = false))
            assertEquals("", plain.getString("helloShape"))
        }
    }

    @Test
    fun ipv4OnlyNetworksKeepTheirAddressPolicyDuringRecovery() {
        assertFalse(AutoRoute.AETHER_H2_IPV6 in AutoPlanner.aetherLane(everything.copy(allowIpv6 = false)))
        val base = """{"transport":"auto","ipScan":"both"}"""
        val ipv6 = AutoPlanner.engineConfig(base, AutoRoute.AETHER_H2_IPV6, deep = false)
        assertEquals("v6", org.json.JSONObject(ipv6).getString("ipScan"))
        assertEquals(AutoRoute.AETHER_H2_IPV6, AutoRoute.ofEngineConfig(ipv6))
    }

    @Test
    fun deepSearchStillHasItsFullBudgetAfterFastRungs() {
        val base = """{"transport":"auto","scanMode":"balanced","ipScan":"both"}"""
        val fast = AutoPlanner.engineConfig(base, AutoRoute.AETHER_H2_RECORDS, deep = false)
        val deep = org.json.JSONObject(AutoPlanner.engineConfig(base, AutoRoute.AETHER_H2_FULL, deep = true))
        assertTrue(org.json.JSONObject(fast).getBoolean("fastConnect"))
        assertFalse(deep.getBoolean("fastConnect"))
        assertEquals("balanced", deep.getString("scanMode"))
    }

    @Test
    fun standaloneAutomaticConnectionsCanReachEveryRecoveryProfile() {
        val base = """{"transport":"auto","ipScan":"both","scanMode":"balanced"}"""
        val lane = AutoPlanner.aetherLane(everything)
        val attempted = lane.indices.map { index ->
            AutoRoute.ofEngineConfig(AutoPlanner.recoveryAttemptConfig(base, everything, null, index))
        }
        assertEquals(lane, attempted)
        val remembered = AutoPlanner.recoveryAttemptConfig(base, everything, AutoRoute.AETHER_H2_RECORDS, 0)
        assertEquals(AutoRoute.AETHER_H2_RECORDS, AutoRoute.ofEngineConfig(remembered))
    }

}
