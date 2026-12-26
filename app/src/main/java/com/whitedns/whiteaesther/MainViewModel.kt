package com.whitedns.whiteaesther

import com.whitedns.whiteaesther.data.AetherProfile
import com.whitedns.whiteaesther.data.AetherProfileChange
import com.whitedns.whiteaesther.data.AetherProfileImport
import com.whitedns.whiteaesther.data.AetherProfileLibrary
import com.whitedns.whiteaesther.data.AetherSubscription

import android.app.Application
import android.os.FileObserver
import androidx.annotation.StringRes
import com.whitedns.whiteaesther.data.AddressFamily
import com.whitedns.whiteaesther.core.AppLocale
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.whitedns.whiteaesther.core.ChainController
import com.whitedns.whiteaesther.core.ChainNode
import com.whitedns.whiteaesther.core.DiagRegion
import com.whitedns.whiteaesther.core.EndpointDiscovery
import com.whitedns.whiteaesther.core.NetworkDiagSummary
import com.whitedns.whiteaesther.core.NetworkDiagnostics
import com.whitedns.whiteaesther.core.NativeEndpointDiscovery
import com.whitedns.whiteaesther.core.DiscoveryStage
import com.whitedns.whiteaesther.core.DiscoveryUpdate
import com.whitedns.whiteaesther.data.EndpointDiscoveryMemory
import com.whitedns.whiteaesther.core.EndpointScanResult
import com.whitedns.whiteaesther.core.MoatClient
import com.whitedns.whiteaesther.core.TorBridges
import com.whitedns.whiteaesther.core.NativeAetherBridge
import com.whitedns.whiteaesther.core.PsiphonConfig
import com.whitedns.whiteaesther.data.AddressReporter
import com.whitedns.whiteaesther.data.AppRelease
import com.whitedns.whiteaesther.data.AppUpdateManager
import com.whitedns.whiteaesther.data.UpdateDownload
import com.whitedns.whiteaesther.data.AppSettings
import com.whitedns.whiteaesther.data.Carrier
import com.whitedns.whiteaesther.data.EndpointMode
import com.whitedns.whiteaesther.data.ScanStrategy
import com.whitedns.whiteaesther.data.EngineMode
import com.whitedns.whiteaesther.data.TorBridge
import com.whitedns.whiteaesther.data.TlsFragmentMode
import com.whitedns.whiteaesther.data.TunnelProtocol
import com.whitedns.whiteaesther.data.SettingsRepository
import com.whitedns.whiteaesther.data.AutoPlanner
import com.whitedns.whiteaesther.data.UpdateChecker
import com.whitedns.whiteaesther.service.NetworkIdentity
import com.whitedns.whiteaesther.service.AetherVpnService
import com.whitedns.whiteaesther.service.EngineLog
import com.whitedns.whiteaesther.service.EngineStage
import com.whitedns.whiteaesther.service.LogLevel
import com.whitedns.whiteaesther.service.EngineStatusStore
import com.whitedns.whiteaesther.service.TrafficMeter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Something the bridge fetch has to say, and whether it is a fault.
 *
 * Tor answering "nothing recommended here" is not a failure and must not be
 * dressed as one; failing to reach Tor at all is.
 */
data class BridgeMessage(val text: String, val isError: Boolean)

/** Something to tell the user about their identity, after an export or import. */
data class IdentityMessage(val text: String, val isError: Boolean = false)

data class NetworkDiagUiState(
    val available: Boolean = false,
    val running: Boolean = false,
    val cancelling: Boolean = false,
    val region: DiagRegion = DiagRegion.IR,
    val quickOnly: Boolean = true,
    val stage: String = "",
    val percent: Int = 0,
    val detail: String = "",
    val summary: NetworkDiagSummary? = null,
    val htmlPath: String? = null,
    val error: String? = null,
    val appliedMessage: String? = null,
)

enum class EndpointOperation {
    SCANNING,
    TESTING,
    CANCELLING,
}

data class EndpointScannerState(
    val operation: EndpointOperation? = null,
    val results: List<EndpointScanResult> = emptyList(),
    val message: String? = null,
    val error: String? = null,
    val discovery: DiscoveryUpdate? = null,
)

/**
 * What the running chain has to say about its nodes.
 *
 * [available] is separate from an empty list on purpose. No nodes because the
 * chain is not running, and no nodes because the subscription returned none, are
 * different problems and the screen says different things about them.
 */
data class ChainState(
    val available: Boolean = false,
    val nodes: List<ChainNode> = emptyList(),
    val selected: String? = null,
    val busy: Boolean = false,
    /**
     * How far a delay run has got, as done to total.
     *
     * A thousand nodes take minutes however they are batched, and "Testing…"
     * with no number is indistinguishable from a run that has died.
     */
    val testProgress: Pair<Int, Int>? = null,
    val error: String? = null,
    /** The engine is running a configuration the settings no longer describe. */
    val stale: Boolean = false,
    /** The node automatic selection is using right now, while connected. */
    val automaticPick: String? = null,
)

/**
 * The address seen on each side of the tunnel.
 *
 * Both nullable and for different reasons. [real] is absent until the app has
 * been open while disconnected long enough to look it up; [tunnel] is absent
 * whenever no session is carrying traffic.
 */
data class AddressPair(
    val real: String? = null,
    val tunnel: String? = null,
    /** The exit's country as the trace endpoint names it; null until measured. */
    val tunnelCountry: String? = null,
    /** How long the measuring request took through the tunnel. */
    val tunnelLatencyMs: Long? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    /**
     * A string resource, in whatever language the app is set to.
     *
     * These messages are read on screen, so they follow the setting rather than
     * the phone. The context an AndroidViewModel holds is the application's,
     * which the activity's locale wrapping never touches -- so it is wrapped
     * here on the way past.
     */
    private fun say(@StringRes id: Int, vararg args: Any): String =
        AppLocale.wrap(getApplication<Application>()).getString(id, *args)

    private val repository = SettingsRepository(application)
    // Reaches the same mihomo the service is running: there is one per process.
    private val chain = ChainController(application)

    val settings = repository.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AppSettings(),
    )

    /**
     * Whether [settings] holds what is on disk yet, or still the placeholder.
     *
     * DataStore cannot be read synchronously, so the first value every screen
     * sees is a default that agrees with nothing the user has chosen. Most of
     * the interface can live with that for a frame. Anything that acts on a
     * setting rather than drawing it cannot: the placeholder says the language
     * is System, and an activity built for Persian read that as a change and
     * rebuilt itself, only to be told the same thing again by the next
     * placeholder -- a loop that never reached the real value.
     */
    val settingsLoaded: StateFlow<Boolean> = repository.settings
        .map { true }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = false,
        )
    val engineStatus = EngineStatusStore.status
    private val mutableEndpointScannerState = MutableStateFlow(EndpointScannerState())
    val endpointScannerState = mutableEndpointScannerState.asStateFlow()
    private val mutableNetworkDiagState = MutableStateFlow(
        NetworkDiagUiState(available = NetworkDiagnostics.isAvailable()),
    )
    val networkDiagState = mutableNetworkDiagState.asStateFlow()
    private var networkDiagJob: Job? = null
    private var updateJob: Job? = null
    private var endpointJob: Job? = null
    private var endpointDiscovery: EndpointDiscovery? = null
    private val endpointMemory = EndpointDiscoveryMemory(application)
    private var realAddressJob: Job? = null
    private var bridgeJob: Job? = null

    /** Whether a bridge fetch is in flight, for the button that started it. */
    private val mutableBridgesFetching = MutableStateFlow(false)
    val bridgesFetching = mutableBridgesFetching.asStateFlow()

    /**
     * What the last bridge fetch had to say, and whether it went wrong.
     *
     * The two are separate because they read differently. "Tor recommends
     * nothing for your country" is Tor saying this network needs no help, which
     * is true of most of the world; painting that red tells the user something
     * broke when nothing did.
     */
    private val mutableBridgesMessage = MutableStateFlow<BridgeMessage?>(null)
    val bridgesMessage = mutableBridgesMessage.asStateFlow()

    /**
     * The exit countries Psiphon has said it has.
     *
     * Read from what the Psiphon process last wrote, because it is another
     * process. Empty until tunnel-core has run once and said what it has,
     * which is honest: nothing knows what Psiphon has until Psiphon says.
     */
    private val mutablePsiphonRegions = MutableStateFlow(emptyList<String>())
    val psiphonRegions = mutablePsiphonRegions.asStateFlow()

    /**
     * Notices the Psiphon process writing the list, and re-reads it.
     *
     * Until this existed the only trigger was a change of [EngineStage], and
     * tunnel-core reports its countries mid-session -- so the answer landed on
     * disk while the screen was open and the picker went on showing whatever it
     * had read when the stage last moved, often nothing at all.
     *
     * The directory rather than the file: the writer renames a temporary over
     * it, and an observer holding the old file would be watching an inode
     * nothing writes to again.
     */
    @Suppress("DEPRECATION")
    private val regionWatch = object : FileObserver(
        PsiphonConfig.dataDirectory(application).absolutePath,
        MOVED_TO or CLOSE_WRITE,
    ) {
        override fun onEvent(event: Int, path: String?) {
            if (path != null && path != REGIONS_FILE) return
            readPsiphonRegions()
        }
    }.also { runCatching { it.startWatching() } }

    // Seeded with what the build can do, rather than waiting for a refresh
    // that only happens once connected. Whether the library is present is known
    // from the start, and the screen has to say so before the user configures
    // something that can never run.
    private val mutableIdentityMessage = MutableStateFlow<IdentityMessage?>(null)
    val identityMessage = mutableIdentityMessage.asStateFlow()

    /**
     * The address the internet sees, on each side of the tunnel.
     *
     * Two separate lookups rather than one refreshed: the address without the
     * tunnel is only ever read while there is no tunnel. It is re-read each
     * time the app is idle, because a phone changes networks and the answer
     * changes with them, but never while a session is up -- asking then would
     * push the user's real address out past the thing hiding it.
     */
    private val mutableAddresses = MutableStateFlow(AddressPair())
    val addresses = mutableAddresses.asStateFlow()

    val traffic = TrafficMeter.sample

    /**
     * A newer release, once one has been seen. Null the rest of the time.
     */
    private val mutableUpdate = MutableStateFlow<UpdateChecker.Available?>(null)
    val update = mutableUpdate.asStateFlow()

    private val updates = AppUpdateManager(application)

    /**
     * The release this phone could install, once one has been found.
     *
     * Separate from [update], which only knows a version is out. This one has
     * been checked against what is installed -- same package, newer version,
     * this architecture -- and carries the assets to fetch.
     */
    private val mutableInstallable = MutableStateFlow<AppRelease?>(null)
    val installable = mutableInstallable.asStateFlow()

    private val mutableDownload = MutableStateFlow<UpdateDownload>(UpdateDownload.Idle)
    val updateDownload = mutableDownload.asStateFlow()

    /**
     * Whether an update may be fetched right now, rather than opened in a
     * browser.
     *
     * The download does not go through this app's proxy — the downloader is a
     * system service, outside this process — so only a whole-device tunnel
     * carries it. Anywhere else the user gets the release page, which is what
     * they had before.
     */
    val canInstallInPlace: StateFlow<Boolean> = combine(
        repository.settings,
        EngineStatusStore.status,
        mutableInstallable,
    ) { settings, status, release ->
        release != null && updates.mayDownload(
            coverage = settings.coverage(),
            connected = status.stage == EngineStage.CONNECTED,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = false,
    )

    /**
     * Fetches the release and follows it until it has arrived or failed.
     *
     * The download itself is the system downloader's, so it survives this
     * process; what is watched here is only its progress. Verification happens
     * where the file lands, in [AppUpdateManager], not here.
     */
    fun downloadUpdate() {
        val release = mutableInstallable.value ?: return
        if (updateJob?.isActive == true) return
        updateJob = viewModelScope.launch {
            mutableDownload.value = UpdateDownload.Running(0L, release.apk?.size ?: 0L)
            val started = runCatching { updates.download(release) }
            started.exceptionOrNull()?.let { error ->
                mutableDownload.value = UpdateDownload.Failed(
                    error.message ?: say(R.string.the_update_could_not_be_verified),
                )
                return@launch
            }
            while (true) {
                val state = runCatching { updates.progress(release) }
                    .getOrElse {
                        UpdateDownload.Failed(
                            it.message ?: say(R.string.the_update_could_not_be_verified),
                        )
                    }
                mutableDownload.value = state
                if (state !is UpdateDownload.Running) return@launch
                delay(UPDATE_POLL_MS)
            }
        }
    }

    /**
     * Whether this build updates itself at all.
     *
     * False in an F-Droid build, where F-Droid does it. The interface needs the
     * difference: "not right now, because of your coverage" and "never, this
     * build does not do that" are not the same thing to explain.
     */
    val updatesInPlace: Boolean get() = updates.selfUpdates

    fun cancelUpdateDownload() {
        updateJob?.cancel()
        updateJob = null
        viewModelScope.launch {
            updates.cancel()
            mutableDownload.value = UpdateDownload.Idle
        }
    }

    /** Remembers that the user said no, so the same version stops asking. */
    fun skipUpdate() {
        mutableInstallable.value?.version?.let(updates::skip)
        cancelUpdateDownload()
        mutableInstallable.value = null
        dismissUpdate()
    }

    /**
     * Whether the user has switched IPv6 off.
     *
     * The setting names what the tunnel scans, but a screen that shows an IPv6
     * address while the switch says IPv4 only reads as the switch doing
     * nothing, so the lookup follows it too.
     *
     * Read from the repository rather than from [settings]. That flow is a
     * stateIn holding AppSettings() until DataStore answers, and this runs from
     * onResume -- early enough to see the placeholder, which allows both families.
     * The address lookup was therefore deciding by the default instead of by
     * the user, and kept showing the IPv6 address it was meant to discard.
     */
    private suspend fun ipv4Only(): Boolean = repository.settings.first().addresses == AddressFamily.V4

    /**
     * Whether a second hop is carrying this session's traffic.
     *
     * When it is, the exit belongs to the chain's node rather than to
     * Cloudflare, and nothing reachable from this process can measure it.
     */
    private suspend fun chainCarriesTraffic(): Boolean {
        val current = repository.settings.first()
        // chainForService, not chain: proxy profiles turn the chain on there.
        return current.chainForService().enabled
    }

    /** Stops asking about this version. */
    fun dismissUpdate() {
        val available = mutableUpdate.value ?: return
        mutableUpdate.value = null
        viewModelScope.launch { UpdateChecker.dismiss(getApplication(), available.version) }
    }


    init {
        watchConnectionForAddresses()
        sampleTrafficWhileConnected()
        viewModelScope.launch {
            // Still on every change of stage, as well as on the watch above: a
            // file written while this screen was not running produces no event
            // to catch up on, and the first read has to come from somewhere.
            EngineStatusStore.status
                .map { it.stage }
                .distinctUntilChanged()
                .collect { readPsiphonRegions() }
        }
    }

    private fun readPsiphonRegions() {
        viewModelScope.launch {
            val known = withContext(Dispatchers.IO) {
                PsiphonConfig.availableRegions(getApplication())
            }
            // Only forward. The writer already refuses to record an empty
            // answer; this is the same rule for a read that raced a rename.
            if (known.isNotEmpty()) mutablePsiphonRegions.value = known
        }
    }

    /**
     * Reads the real address now, while nothing is carrying traffic.
     *
     * Called when the app is opened and idle. A user who installs, connects
     * immediately and never opens the app while disconnected simply has no
     * before-figure, which is better than fetching one through the tunnel and
     * labelling the tunnel's own exit as theirs.
     */
    fun captureRealAddressIfIdle() {
        if (EngineStatusStore.status.value.stage != EngineStage.IDLE) return
        // One at a time. onResume and the idle transition both arrive here, and
        // often within the same moment; two fetches would race to write one
        // field and the loser's answer would be the one left on screen.
        if (realAddressJob?.isActive == true) return
        realAddressJob = viewModelScope.launch {
            val ipv4Only = ipv4Only()
            val stored = AddressReporter.realAddress(getApplication(), ipv4Only)
            // Shown first so the row is filled while the network is asked, then
            // replaced by whatever the network answers.
            if (stored != null && mutableAddresses.value.real != stored) {
                mutableAddresses.value = mutableAddresses.value.copy(real = stored)
            }
            // Asked again every time, not only when nothing is stored. The
            // stored answer was true of the network that produced it: move from
            // wifi to mobile data, or let the ISP hand out a new address, and
            // it becomes a confident lie that nothing in the app can clear --
            // the first reading a device ever took would outlive every network
            // it went on to join. Refreshing is unsafe only while a tunnel is
            // carrying traffic, and this returns above when one is.
            val fresh = AddressReporter.captureRealAddress(getApplication(), ipv4Only)
            // Offline, or a blocked trace, leaves the stored answer standing
            // rather than blanking a field the user was reading.
            mutableAddresses.value = mutableAddresses.value.copy(real = fresh ?: stored)
        }
    }

    private fun watchConnectionForAddresses() {
        viewModelScope.launch {
            EngineStatusStore.status
                .map { it.stage }
                .distinctUntilChanged()
                .collect { stage ->
                    when (stage) {
                        EngineStage.CONNECTED -> {
                            mutableAddresses.value = mutableAddresses.value.copy(
                                tunnel = null, tunnelCountry = null, tunnelLatencyMs = null,
                            )
                            // The connect screen names the live node without the list being opened.
                            if (chainCarriesTraffic()) {
                                val live = withContext(Dispatchers.IO) { chain.nodes() }
                                mutableChainState.value = mutableChainState.value.copy(
                                    available = chain.isAvailable,
                                    nodes = live.nodes,
                                    selected = live.selected,
                                    automaticPick = live.automaticPick,
                                )
                            }
                            // With the exit chain running this process is kept
                            // off its own interface -- deliberately, or the
                            // engine's and mihomo's own sockets would be
                            // captured by the tunnel they are building. A probe
                            // from here therefore leaves by the physical
                            // network and reports the address the tunnel exists
                            // to hide. It said "seen by websites" over the
                            // user's real IP.
                            val carrierPort = EngineStatusStore.status.value.carrierSocksPort
                            val exit = when {
                                // The chain's node is the exit, asked through
                                // mihomo's own authenticated loopback listener.
                                chainCarriesTraffic() -> chain.probe?.let { (port, auth) ->
                                    AddressReporter.carrierExit(port, auth)
                                }
                                // A carrier, asked through its own listener.
                                // Measuring it the ordinary way reports this
                                // phone's address under a heading that says the
                                // opposite, because this process is excluded
                                // from the interface on purpose -- which is
                                // exactly what it did before this existed.
                                carrierPort != null -> AddressReporter.carrierExit(carrierPort)
                                else -> AddressReporter.tunnelExit(ipv4Only())
                            }
                            mutableAddresses.value = mutableAddresses.value.copy(
                                tunnel = exit?.ip, tunnelCountry = exit?.country, tunnelLatencyMs = exit?.latencyMs,
                            )
                            // Only here, and both of them. Asking GitHub from
                            // an unprotected socket would tell the network this
                            // device runs a circumvention tool; inside the
                            // tunnel it is just more session traffic.
                            mutableInstallable.value = runCatching {
                                updates.check(acceptPrereleases = false)
                            }.getOrNull()
                            mutableUpdate.value = UpdateChecker.check(
                                getApplication(),
                                BuildConfig.VERSION_NAME,
                            )
                        }
                        EngineStage.IDLE -> {
                            mutableAddresses.value = mutableAddresses.value.copy(
                                tunnel = null, tunnelCountry = null, tunnelLatencyMs = null,
                            )
                            captureRealAddressIfIdle()
                        }
                        else -> mutableAddresses.value = mutableAddresses.value.copy(
                            tunnel = null, tunnelCountry = null, tunnelLatencyMs = null,
                        )
                    }
                }
        }
    }

    /**
     * One reading a second, and only while something is running.
     *
     * Sampling a stopped tunnel would burn a wake-up per second to report
     * zero, which is the sort of thing that turns into a battery complaint.
     */
    private fun sampleTrafficWhileConnected() {
        viewModelScope.launch {
            while (true) {
                if (EngineStatusStore.status.value.stage == EngineStage.CONNECTED) {
                    withContext(Dispatchers.IO) { TrafficMeter.sampleNow() }
                }
                delay(TRAFFIC_SAMPLE_MS)
            }
        }
    }

    private val mutableChainState = MutableStateFlow(ChainState(available = chain.isAvailable))
    val chainState = mutableChainState.asStateFlow()
    private var chainJob: Job? = null

    private var pendingRestart: Job? = null

    val aetherProfiles = repository.aetherProfiles.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), AetherProfileLibrary(),
    )

    suspend fun importAetherProfiles(input: String?): AetherProfileImport = withContext(Dispatchers.IO) {
        val value = input?.trim() ?: requireNotNull(repository.aetherSubscriptionUrl())
        val source = value.takeIf { it.startsWith("https://", ignoreCase = true) }
        val imported = if (source == null) {
            AetherProfileImport(listOf(requireNotNull(AetherProfile.parse(value))), 0)
        } else {
            AetherSubscription.fetch(source)
        }
        repository.importAetherProfiles(imported.profiles, source)
        imported
    }

    suspend fun changeAetherProfile(change: AetherProfileChange) {
        if (repository.changeAetherProfile(change)) restartAfterAetherProfileChange()
    }

    private suspend fun restartAfterAetherProfileChange() {
        pendingRestart?.cancel()
        if (sessionRunning()) restartWith(repository.settings.first().forConnection())
    }

    fun selectAetherProfile(profile: AetherProfile?) {
        viewModelScope.launch {
            if (repository.settings.first().aetherProfile == profile) return@launch
            repository.selectAetherProfile(profile)
            restartAfterAetherProfileChange()
        }
    }

    fun save(settings: AppSettings) = save(settings, clearProfile = false)

    fun selectManualMethod(settings: AppSettings) = save(settings, clearProfile = true)

    private fun save(settings: AppSettings, clearProfile: Boolean) {
        viewModelScope.launch {
            val previous = repository.settings.first()
            repository.save(settings, clearAetherProfile = clearProfile)
            val profileCleared = clearProfile && previous.aetherProfile != null
            if ((!profileCleared && !settings.connectionChoiceChanged(previous)) || !sessionRunning()) return@launch
            // The rule fields save on every keystroke. A reconnect per letter
            // would drop the connection over and over while someone types, so a
            // change to the rules alone waits for the typing to stop.
            val rulesOnly = !previous.copy(
                routeBlock = settings.routeBlock, routeDirect = settings.routeDirect, routeSniff = settings.routeSniff,
            ).connectionChoiceChanged(settings)
            pendingRestart?.cancel()
            pendingRestart = viewModelScope.launch {
                if (rulesOnly && !profileCleared) delay(RULE_EDIT_SETTLE_MS)
                val latest = repository.settings.first().forConnection()
                if (sessionRunning()) restartWith(latest)
            }
        }
    }

    private fun sessionRunning(): Boolean =
        EngineStatusStore.status.value.stage in setOf(EngineStage.PREPARING, EngineStage.CONNECTING, EngineStage.CONNECTED)

    private fun restartWith(settings: AppSettings) {
        if (settings.endpointValidationError() != null ||
            settings.tlsOptions.validationError(settings.fragmentTls, settings.encryptedHello) != null
        ) return
        val context = getApplication<Application>()
        AetherVpnService.start(
            context, settings.toNativeJson(context), settings.chainForService().encode(),
            settings.splitTunnel.encode(), settings.killSwitch, settings.strictKillSwitch,
            settings.carrier, settings.secondCarrier, settings.torBridge, settings.torBridges,
            settings.psiphonRegion, settings.automaticCarrier,
        )
    }

    /**
     * Produces the identity file the user saves before a reinstall.
     *
     * Returns null when there is nothing to export yet, so the caller does not
     * open a file picker for an empty file.
     */
    /**
     * Which framing a scan should sweep first.
     *
     * The same question the connect path asks, answered in the same place. The
     * scanner has no memory of its own -- what connected last is the service's
     * to know -- so it asks with nothing proven, and gets the same answer the
     * connect path would. Asking here rather than writing H2 down keeps it one rule.
     */
    private fun scanFirstFraming(): TunnelProtocol {
        return when (AutoPlanner.framingOrder(provenFraming = null).first()) {
            "h2" -> TunnelProtocol.H2
            else -> TunnelProtocol.H3
        }
    }

    fun exportIdentity(): String? {
        val result = NativeAetherBridge.exportIdentity(identityConfigPath())
        result.exceptionOrNull()?.let { error ->
            mutableIdentityMessage.value = IdentityMessage(
                error.message ?: say(R.string.msg_no_identity_yet),
                isError = true,
            )
            return null
        }
        return result.getOrNull()
    }

    /**
     * Restores an identity, refusing while a tunnel is up.
     *
     * Swapping the identity under a running session would leave the engine
     * carrying traffic for a device it no longer has the keys for, and the
     * failure would arrive much later than the cause.
     */
    fun importIdentity(payload: String) {
        if (EngineStatusStore.status.value.stage != EngineStage.IDLE &&
            EngineStatusStore.status.value.stage != EngineStage.ERROR
        ) {
            mutableIdentityMessage.value =
                IdentityMessage(say(R.string.msg_disconnect_before_import), isError = true)
            return
        }
        val result = NativeAetherBridge.importIdentity(identityConfigPath(), payload)
        mutableIdentityMessage.value = if (result.ok) {
            IdentityMessage(say(R.string.msg_identity_imported))
        } else {
            IdentityMessage(result.error ?: say(R.string.msg_not_an_identity), isError = true)
        }
    }

    /** Reports how saving the backup went, since only the activity can know. */
    fun reportIdentityWrite(error: String?) {
        mutableIdentityMessage.value = if (error == null) {
            IdentityMessage(say(R.string.msg_identity_saved))
        } else {
            IdentityMessage(error, isError = true)
        }
    }

    fun clearIdentityMessage() {
        mutableIdentityMessage.value = null
    }

    /** The base path the engine derives every identity file from. */
    private fun identityConfigPath(): String =
        java.io.File(getApplication<Application>().filesDir, "aether.toml").absolutePath

    /**
     * Reads the node list back from the running chain.
     *
     * There is no list to read when it is not running. The nodes come from a
     * subscription mihomo has fetched and parsed, and fetching it early -- before
     * the tunnel exists -- would send the request over the local network in the
     * clear, which is the one thing dialling through the tunnel exists to avoid.
     */
    fun refreshChainNodes(settings: AppSettings, update: Boolean = false) {
        if (chainJob?.isCompleted == false) return
        chainJob = viewModelScope.launch {
            mutableChainState.value = mutableChainState.value.copy(busy = true, error = null)
            val chainSettings = settings.chainForService()
            if (EngineStatusStore.status.value.stage in setOf(EngineStage.IDLE, EngineStage.ERROR)) {
                try {
                    val (preview, fetchError) = withContext(Dispatchers.IO) {
                        // Unasked, only what a connect would fetch directly anyway.
                        // Update is the user asking for it now, from this device.
                        val fetchError = if (update || dialsNodesDirectly(settings)) {
                            chain.fetchSubscriptions(chainSettings, force = update)
                        } else {
                            null
                        }
                        chain.previewNodes(chainSettings) to fetchError
                    }
                    mutableChainState.value = ChainState(
                        available = chain.isAvailable,
                        nodes = preview.nodes,
                        selected = preview.selected,
                        error = fetchError,
                    )
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    mutableChainState.value = ChainState(available = chain.isAvailable, error = failure.message)
                }
                return@launch
            }
            // Editing a subscription does not reconfigure a chain that is
            // already running, so the engine would answer with the previous
            // one's nodes. Reporting them as the new subscription's is what
            // reads as "deleting it did nothing".
            if (!chain.isRunningConfigCurrent(chainSettings)) {
                mutableChainState.value = ChainState(available = chain.isAvailable, stale = true)
                return@launch
            }
            val updateError = if (update) withContext(Dispatchers.IO) { chain.updateProviders() } else null
            val reported = withContext(Dispatchers.IO) { chain.nodes() }
            mutableChainState.value = ChainState(
                available = chain.isAvailable,
                nodes = reported.nodes,
                selected = reported.selected,
                automaticPick = reported.automaticPick,
                error = updateError,
            )
        }
    }

    /** True when a connect would dial the nodes, and fetch their list, off the tunnel. */
    private fun dialsNodesDirectly(settings: AppSettings): Boolean =
        !settings.automaticCarrier &&
            (settings.carrier == Carrier.PROXY || settings.carrier.usesEngine && !settings.chain.throughTunnel)

    /**
     * Stops a delay run and keeps whatever it measured.
     *
     * Needed once a subscription can carry a thousand nodes: the run is minutes
     * long, and without this the only way out is to leave the screen and hope.
     */
    fun cancelChainTests() {
        chainJob?.cancel()
        chainJob = null
        mutableChainState.value = mutableChainState.value.copy(busy = false, testProgress = null)
        // Disconnected, the test-only engine is being stopped: keep what was measured.
        if (EngineStatusStore.status.value.stage != EngineStage.CONNECTED) return
        viewModelScope.launch {
            val reported = withContext(Dispatchers.IO) { chain.nodes() }
            mutableChainState.value = mutableChainState.value.copy(
                nodes = reported.nodes,
                selected = reported.selected,
                automaticPick = reported.automaticPick,
            )
        }
    }

    /** Switches the live chain, and remembers the choice for the next connect. */
    fun selectChainNode(settings: AppSettings, node: String) {
        // Not dropped while a test runs: a tap that does nothing reads as "cannot choose".
        // Moved before anything blocking. Saving, telling mihomo and reading the
        // list back are three round trips, and until they finished the row the
        // user had just tapped looked unchanged -- which reads as a tap that
        // did not register, so people tap again.
        mutableChainState.value = mutableChainState.value.copy(selected = node)
        viewModelScope.launch {
            // Saved first. If the engine refuses the switch the preference is
            // still what the user asked for, and the next connect honours it --
            // better than a screen that silently reverts.
            repository.save(settings.copy(chain = settings.chain.copy(node = node)))
            if (EngineStatusStore.status.value.stage != EngineStage.CONNECTED) return@launch
            val failure = withContext(Dispatchers.IO) { chain.select(node) }
            val reported = withContext(Dispatchers.IO) { chain.nodes() }
            // A copy, so a test run in progress keeps its progress and busy state.
            mutableChainState.value = mutableChainState.value.copy(
                nodes = reported.nodes,
                selected = reported.selected,
                automaticPick = reported.automaticPick,
                error = failure,
            )
        }
    }

    /**
     * Measures every node.
     *
     * The results come back through mihomo's event stream and land in the log, so
     * this waits before re-reading rather than expecting an answer here.
     */
    /**
     * Measures only the nodes the user ticked.
     *
     * Worth having separately on a large subscription: testing fifty takes the
     * best part of half a minute, and somebody comparing three of them should
     * not have to wait for the other forty-seven.
     */
    fun testChainNodes(only: List<String>) {
        if (chainJob?.isCompleted == false) return
        val supported = mutableChainState.value.nodes.filter { it.supported }.map { it.name }
        val names = only.filter { it in supported }
        if (names.isEmpty()) return
        runDelayTests(names)
    }

    fun testChainNodes() {
        if (chainJob?.isCompleted == false) return
        // Unsupported nodes are skipped rather than measured. A REALITY node
        // fails the handshake, so its delay test times out and reports the node
        // as slow when the engine simply cannot speak to it.
        val names = mutableChainState.value.nodes.filter { it.supported }.map { it.name }
        if (names.isEmpty()) return
        runDelayTests(names)
    }

    /**
     * Measures the nodes a handful at a time, showing results as they arrive.
     *
     * All at once was the bug: fifty delay tests fired together are fifty
     * concurrent requests through one tunnel, and the tunnel saturates. The
     * first few answered and the rest timed out, so most of the list came back
     * blank however long the wait was afterwards.
     *
     * Reading the list between batches also means the pings appear as they are
     * measured rather than all at the end, which on a long list is the
     * difference between progress and a frozen screen.
     */
    private fun runDelayTests(names: List<String>) {
        chainJob = viewModelScope.launch {
            mutableChainState.value = mutableChainState.value.copy(
                busy = true,
                error = null,
                testProgress = 0 to names.size,
            )
            // Disconnected: bring mihomo up just for this run, and down after it.
            val testOnly = EngineStatusStore.status.value.stage in setOf(EngineStage.IDLE, EngineStage.ERROR)
            if (testOnly) {
                val failure = withContext(Dispatchers.IO) {
                    chain.startForTesting(repository.settings.first().chainForService())
                }
                if (failure != null) {
                    mutableChainState.value = mutableChainState.value.copy(busy = false, testProgress = null, error = failure)
                    return@launch
                }
            }
            try {
                measure(names, testOnly)
            } finally {
                // Not if a connect started meanwhile: the session owns mihomo now.
                if (testOnly && EngineStatusStore.status.value.stage in setOf(EngineStage.IDLE, EngineStage.ERROR)) {
                    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { chain.stop() }
                }
            }
        }
    }

    private suspend fun measure(names: List<String>, testOnly: Boolean) {
        var done = 0
        run {
            for (batch in names.chunked(DELAY_TEST_BATCH)) {
                withContext(Dispatchers.IO) { chain.testNodes(batch) }
                delay(DELAY_TEST_BATCH_MS)
                done += batch.size
                // Reading the list back is a JNI call returning every proxy as
                // JSON, so on a thousand nodes it is the expensive half of the
                // loop. Done every few batches rather than every one: often
                // enough to watch pings arrive, rarely enough not to dominate.
                val partial = if (done % (DELAY_TEST_BATCH * REFRESH_EVERY) == 0) {
                    withContext(Dispatchers.IO) { chain.nodes() }
                } else {
                    null
                }
                mutableChainState.value = mutableChainState.value.copy(
                    nodes = partial?.nodes ?: mutableChainState.value.nodes,
                    selected = partial?.selected?.takeUnless { testOnly } ?: mutableChainState.value.selected,
                    automaticPick = partial?.automaticPick?.takeUnless { testOnly } ?: mutableChainState.value.automaticPick,
                    testProgress = done to names.size,
                )
            }
            val reported = withContext(Dispatchers.IO) { chain.nodes() }
            mutableChainState.value = ChainState(
                available = chain.isAvailable,
                nodes = reported.nodes,
                // A test-only engine has not had the saved choice applied.
                selected = if (testOnly) mutableChainState.value.selected else reported.selected,
                automaticPick = if (testOnly) null else reported.automaticPick,
            )
        }
    }

    /**
     * Forgets the endpoint entirely and looks for a new one.
     *
     * Three separate things remember an endpoint, and clearing one of them is
     * what makes this look like it did nothing: the pinned address in settings,
     * the results still listed on screen, and the transport the service saw
     * work last. A pin survives the network it was found on -- an address that
     * answered on home wifi is just an address that times out on mobile data --
     * and with fallback off there is nothing to move on to, so the user reads a
     * dead pin as the app being broken.
     *
     * The scan starts here rather than being left to the next connect so that
     * the reset has something to show for itself.
     */
    fun resetEndpoint(settings: AppSettings) {
        val cleared = settings.withoutPinnedEndpoint()
        endpointMemory.forget(NetworkIdentity.current(getApplication()).key, settings)
        save(cleared)
        AetherVpnService.forgetLastGoodTransport(getApplication())
        mutableEndpointScannerState.value = EndpointScannerState()
        scanEndpoints(cleared)
    }

    /**
     * Asks Tor which bridges to use here, and saves them.
     *
     * Through the running carrier when there is one. That is the part Tor
     * Browser cannot do and this app can: `bridges.torproject.org` is blocked
     * in most of the places its answer is wanted, and this app already has two
     * other ways out of exactly those places. Asked directly only when nothing
     * is up, which is the case where direct is likely to work anyway.
     *
     * The country is the network's, not the exit's. Asked through a tunnel, the
     * service would otherwise be told about Singapore and answer about
     * Singapore, which is useless to somebody in Iran.
     */
    /**
     * The country the fetch will ask about unless told otherwise.
     *
     * Shown so it can be corrected. It comes from the network operator, which
     * is right for somebody at home and wrong for somebody testing for a place
     * they are not -- and Tor answers per country, so asking as the wrong one
     * gets a correct answer to the wrong question.
     */
    fun detectedCountry(): String = MoatClient.country(getApplication())

    fun fetchBridges(settings: AppSettings, country: String = "") {
        if (bridgeJob?.isActive == true) return
        mutableBridgesMessage.value = null
        mutableBridgesFetching.value = true
        bridgeJob = viewModelScope.launch {
            val context = getApplication<Application>()
            val through = EngineStatusStore.status.value
                .takeIf { it.stage == EngineStage.CONNECTED }
                ?.carrierSocksPort
            val asked = country.trim().lowercase().takeIf { it.length == 2 }
                ?: MoatClient.country(context)
            val result = MoatClient.recommendations(asked, through)
            mutableBridgesFetching.value = false

            val recommendations = result.getOrElse { error ->
                EngineLog.record(LogLevel.WARN, "bridges", error.message ?: "fetch failed")
                mutableBridgesMessage.value =
                    BridgeMessage(say(R.string.tor_bridges_failed), isError = true)
                return@launch
            }
            // The first one Tor lists, because it lists them in the order it
            // recommends trying them for that country -- and the app can only
            // run one transport at a time.
            // Two different answers that a single failure message would blur.
            // An empty list is Tor saying this network needs no help -- which is
            // true of most of the world and is not a fault to report as one.
            val best = recommendations.firstOrNull { it.lines.isNotEmpty() }
            if (best == null) {
                mutableBridgesMessage.value = BridgeMessage(
                    say(R.string.tor_bridges_none_recommended, asked.uppercase()),
                    isError = false,
                )
                return@launch
            }
            EngineLog.record(
                LogLevel.INFO,
                "bridges",
                "tor recommends ${best.transport} for $asked: ${best.lines.size} bridges",
            )
            save(
                settings.copy(
                    torBridge = TorBridge.CUSTOM,
                    torBridges = best.lines.joinToString("\n"),
                ),
            )
        }
    }

    fun clearBridgesMessage() {
        mutableBridgesMessage.value = null
    }

    fun scanEndpoints(settings: AppSettings) {
        if (!canRunEndpointOperation()) return
        val network = NetworkIdentity.current(getApplication())
        if (!network.online) {
            mutableEndpointScannerState.value = EndpointScannerState(error = say(R.string.scan_offline))
            return
        }
        val sameNetwork = {
            val current = NetworkIdentity.current(getApplication())
            current.online && current.key == network.key && current.handle == network.handle
        }
        val discovery = EndpointDiscovery(
            backend = NativeEndpointDiscovery(getApplication(), sameNetwork),
            networkUnchanged = sameNetwork,
        )
        endpointDiscovery = discovery
        endpointJob = viewModelScope.launch {
            mutableEndpointScannerState.value = EndpointScannerState(
                operation = EndpointOperation.SCANNING,
                message = say(R.string.scan_preparing),
            )
            val hints = withContext(Dispatchers.IO) { endpointMemory.read(network.key, settings) }
            try {
                val finished = discovery.discover(settings, scanFirstFraming(), hints) { update ->
                    val cancelling = mutableEndpointScannerState.value.operation == EndpointOperation.CANCELLING
                    val terminal = update.stage in setOf(
                        DiscoveryStage.COMPLETE, DiscoveryStage.CANCELLED, DiscoveryStage.NETWORK_CHANGED,
                    )
                    val results = if (update.stage == DiscoveryStage.NETWORK_CHANGED) emptyList() else update.results
                    mutableEndpointScannerState.value = EndpointScannerState(
                        operation = if (terminal) null else if (cancelling) EndpointOperation.CANCELLING else EndpointOperation.SCANNING,
                        results = results,
                        message = when {
                            cancelling && !terminal -> say(R.string.msg_cancelling_scan)
                            update.stage == DiscoveryStage.REMEMBERED -> say(R.string.scan_rechecking)
                            update.stage == DiscoveryStage.CONFIRMING -> say(R.string.scan_confirming)
                            update.stage == DiscoveryStage.CANCELLED -> say(R.string.msg_scan_cancelled)
                            update.stage == DiscoveryStage.NETWORK_CHANGED -> say(R.string.scan_network_changed)
                            update.stage == DiscoveryStage.COMPLETE -> say(R.string.scan_finished, results.size, results.count { it.successfulChecks > 0 })
                            else -> say(R.string.scan_searching, update.pass, say(update.profile?.transport?.label ?: R.string.protocol_automatic))
                        },
                        error = if (update.stage == DiscoveryStage.COMPLETE && results.isEmpty()) say(R.string.scan_no_route) else null,
                        discovery = update,
                    )
                }
                if (finished.stage == DiscoveryStage.COMPLETE) {
                    withContext(Dispatchers.IO) { endpointMemory.write(network.key, settings, finished.results) }
                }
            } finally {
                endpointDiscovery = null
                val state = mutableEndpointScannerState.value
                if (state.operation != null) mutableEndpointScannerState.value = state.copy(operation = null)
            }
        }
    }

    fun testEndpoint(settings: AppSettings) {
        val validationError = settings.copy(endpointMode = EndpointMode.CUSTOM_ONLY)
            .endpointValidationError()
        if (validationError != null) {
            mutableEndpointScannerState.value = EndpointScannerState(
                results = mutableEndpointScannerState.value.results,
                error = say(validationError),
            )
            return
        }
        if (!canRunEndpointOperation()) return
        endpointJob = viewModelScope.launch {
            mutableEndpointScannerState.value = EndpointScannerState(
                operation = EndpointOperation.TESTING,
                results = mutableEndpointScannerState.value.results,
                message = say(R.string.msg_testing_endpoint),
            )
            // The check "Find endpoints" confirms results with: real traffic
            // through a fresh tunnel. A handshake-only check here disagreed
            // with the list beside it, failing endpoints the list had passed.
            val config = settings.copy(
                endpointMode = EndpointMode.CUSTOM_ONLY,
                scanStrategy = ScanStrategy.IRONCLAD,
            ).toNativeJson(getApplication())
            val result = withContext(Dispatchers.IO) { NativeAetherBridge.testEndpoint(config) }
            result.fold(
                onSuccess = { endpoint ->
                    mutableEndpointScannerState.value = EndpointScannerState(
                        results = mutableEndpointScannerState.value.results,
                        message = "${endpoint.peer} validated in ${endpoint.rttMillis} ms",
                    )
                },
                onFailure = { error ->
                    mutableEndpointScannerState.value = EndpointScannerState(
                        results = mutableEndpointScannerState.value.results,
                        error = error.message ?: say(R.string.msg_endpoint_test_failed),
                    )
                },
            )
        }
    }

    fun cancelEndpointScan() {
        if (mutableEndpointScannerState.value.operation != EndpointOperation.SCANNING) return
        endpointDiscovery?.cancel()
        NativeAetherBridge.cancelScan()
        mutableEndpointScannerState.value = mutableEndpointScannerState.value.copy(
            operation = EndpointOperation.CANCELLING,
            message = say(R.string.msg_cancelling_scan),
        )
    }

    private fun canRunEndpointOperation(): Boolean {
        if (endpointJob?.isCompleted == false) return false
        if (EngineStatusStore.status.value.stage !in setOf(EngineStage.IDLE, EngineStage.ERROR)) {
            mutableEndpointScannerState.value = EndpointScannerState(
                results = mutableEndpointScannerState.value.results,
                error = say(R.string.msg_disconnect_before_scan),
            )
            return false
        }
        return true
    }

    fun setNetworkDiagRegion(region: DiagRegion) {
        mutableNetworkDiagState.value = mutableNetworkDiagState.value.copy(region = region)
    }

    fun setNetworkDiagQuickOnly(quickOnly: Boolean) {
        mutableNetworkDiagState.value = mutableNetworkDiagState.value.copy(quickOnly = quickOnly)
    }

    fun startNetworkDiagnostics(redactIp: Boolean) {
        val current = mutableNetworkDiagState.value
        if (!current.available || current.running) return
        if (EngineStatusStore.status.value.stage !in setOf(EngineStage.IDLE, EngineStage.ERROR)) {
            mutableNetworkDiagState.value = current.copy(
                error = say(R.string.net_diag_disconnect_first),
                appliedMessage = null,
            )
            return
        }
        val tag = AppLocale.current(getApplication())
        val lang = if (tag == "fa" || (tag.isEmpty() && java.util.Locale.getDefault().language == "fa")) "fa" else "en"
        mutableNetworkDiagState.value = current.copy(
            running = true,
            cancelling = false,
            stage = "starting",
            percent = 2,
            detail = "",
            error = null,
            appliedMessage = null,
            summary = null,
            htmlPath = null,
        )
        networkDiagJob?.cancel()
        networkDiagJob = viewModelScope.launch {
            val started = withContext(Dispatchers.IO) {
                NetworkDiagnostics.startFullDiag(
                    context = getApplication(),
                    region = current.region,
                    quick = current.quickOnly,
                    skipSpeedtest = current.quickOnly,
                    redactIp = redactIp,
                    lang = lang,
                    useSocketProtector = false,
                )
            }
            val runId = started.getOrElse { err ->
                mutableNetworkDiagState.value = mutableNetworkDiagState.value.copy(
                    running = false,
                    cancelling = false,
                    error = say(R.string.net_diag_failed, err.message ?: "unknown"),
                )
                return@launch
            }
            while (true) {
                delay(350L)
                val polled = withContext(Dispatchers.IO) { NetworkDiagnostics.pollDiag() }
                    .getOrElse { err ->
                        mutableNetworkDiagState.value = mutableNetworkDiagState.value.copy(
                            running = false,
                            cancelling = false,
                            error = say(R.string.net_diag_failed, err.message ?: "unknown"),
                        )
                        return@launch
                    }
                if (polled.runId != 0L && runId != 0L && polled.runId != runId) continue
                mutableNetworkDiagState.value = mutableNetworkDiagState.value.copy(
                    running = polled.running,
                    cancelling = if (polled.done) false else mutableNetworkDiagState.value.cancelling,
                    stage = polled.stage,
                    percent = polled.percent,
                    detail = polled.detail,
                    summary = polled.summary ?: mutableNetworkDiagState.value.summary,
                    htmlPath = polled.htmlPath ?: mutableNetworkDiagState.value.htmlPath,
                    error = if (polled.done && polled.error != null && polled.stage != "cancelled") {
                        say(R.string.net_diag_failed, polled.error)
                    } else null,
                )
                if (polled.done || !polled.running) break
            }
        }
    }

    fun cancelNetworkDiagnostics() {
        val current = mutableNetworkDiagState.value
        if (!current.running) return
        mutableNetworkDiagState.value = current.copy(cancelling = true)
        viewModelScope.launch(Dispatchers.IO) {
            NetworkDiagnostics.cancelDiag()
        }
    }

    fun applyRecommendedDiagnosticsSettings() {
        val summary = mutableNetworkDiagState.value.summary ?: return
        val current = settings.value
        var updated = current
        if (summary.suggestsHeaderSplit()) {
            updated = updated.copy(
                fragmentTls = true,
                tlsOptions = updated.tlsOptions.copy(fragmentMode = TlsFragmentMode.HEADER_SPLIT),
            )
        } else if (summary.suggestsRecordSplit()) {
            updated = updated.copy(
                fragmentTls = true,
                tlsOptions = updated.tlsOptions.copy(fragmentMode = TlsFragmentMode.RECORDS),
            )
        }
        summary.suggestedEchDns()?.let { echDns ->
            updated = updated.copy(
                tlsOptions = updated.tlsOptions.copy(echDns = echDns),
            )
        }
        if (updated != current) {
            save(updated)
            mutableNetworkDiagState.value = mutableNetworkDiagState.value.copy(
                appliedMessage = say(R.string.net_diag_applied),
            )
        }
    }

    fun clearNetworkDiagnostics() {
        if (mutableNetworkDiagState.value.running) return
        mutableNetworkDiagState.value = NetworkDiagUiState(
            available = NetworkDiagnostics.isAvailable(),
            region = mutableNetworkDiagState.value.region,
            quickOnly = mutableNetworkDiagState.value.quickOnly,
        )
    }

    override fun onCleared() {
        runCatching { regionWatch.stopWatching() }
        endpointDiscovery?.cancel()
        NativeAetherBridge.cancelScan()
        endpointJob?.cancel()
        if (mutableNetworkDiagState.value.running) {
            NetworkDiagnostics.cancelDiag()
        }
        networkDiagJob?.cancel()
        chainJob?.cancel()
        super.onCleared()
    }

    private companion object {
        /** How often the system downloader is asked where it has got to. */
        const val UPDATE_POLL_MS = 700L

        /** What the Psiphon process names the file this watches for. */
        const val REGIONS_FILE = "regions.txt"

        /**
         * How many nodes are measured at once.
         *
         * Small enough that one tunnel carries them without the tests starving
         * each other, large enough that a long list does not take all evening.
         */
        const val DELAY_TEST_BATCH = 16

        /** One batch's wait, now that it is not counted per node. */
        const val DELAY_TEST_BATCH_MS = 6_000L

        /** Batches between full re-reads of the list. */
        const val REFRESH_EVERY = 4

        /** One second: fast enough to read as live, slow enough to be free. */
        const val TRAFFIC_SAMPLE_MS = 1_000L
        const val RULE_EDIT_SETTLE_MS = 1_500L
    }
}
