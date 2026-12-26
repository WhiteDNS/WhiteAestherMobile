package com.whitedns.whiteaesther.ui

import androidx.annotation.StringRes
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalContext
import android.content.Intent
import com.whitedns.whiteaesther.data.AddressFamily
import com.whitedns.whiteaesther.WorkerSetupActivity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.whitedns.whiteaesther.AddressPair
import com.whitedns.whiteaesther.EndpointOperation
import com.whitedns.whiteaesther.BridgeMessage
import com.whitedns.whiteaesther.EndpointScannerState
import com.whitedns.whiteaesther.IdentityMessage
import com.whitedns.whiteaesther.R
import com.whitedns.whiteaesther.data.AppLanguage
import com.whitedns.whiteaesther.data.AppSettings
import com.whitedns.whiteaesther.data.RoutingPreset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.whitedns.whiteaesther.NetworkDiagUiState
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.whitedns.whiteaesther.core.CarrierStage
import com.whitedns.whiteaesther.core.DiagRegion
import com.whitedns.whiteaesther.core.EndpointProbeProfile
import com.whitedns.whiteaesther.core.NetworkDiagSummary
import com.whitedns.whiteaesther.core.applyTo
import com.whitedns.whiteaesther.data.Carrier
import com.whitedns.whiteaesther.core.TorBridges
import com.whitedns.whiteaesther.data.TorBridge
import com.whitedns.whiteaesther.data.EndpointAddress
import com.whitedns.whiteaesther.data.EndpointFamily
import com.whitedns.whiteaesther.data.EndpointMode
import com.whitedns.whiteaesther.data.EngineMode
import com.whitedns.whiteaesther.data.LanNoticeLevel
import com.whitedns.whiteaesther.data.LocalAddress
import com.whitedns.whiteaesther.data.ScanStrategy
import com.whitedns.whiteaesther.data.ThemeMode
import com.whitedns.whiteaesther.data.TunnelProtocol
import com.whitedns.whiteaesther.data.TlsFragmentMode
import com.whitedns.whiteaesther.data.MasqueOpener
import com.whitedns.whiteaesther.data.UpdateChecker
import com.whitedns.whiteaesther.service.EngineStage
import com.whitedns.whiteaesther.service.HopStatus
import com.whitedns.whiteaesther.service.EngineStatus
import com.whitedns.whiteaesther.service.LogEntry
import com.whitedns.whiteaesther.service.LogLevel
import com.whitedns.whiteaesther.service.TrafficSample
import com.whitedns.whiteaesther.data.UpdateDownload
import com.whitedns.whiteaesther.service.formatBytes
import java.io.File
import com.whitedns.whiteaesther.service.formatRate
import com.whitedns.whiteaesther.ui.theme.AetherTheme
import com.whitedns.whiteaesther.ui.theme.AetherType
import kotlinx.coroutines.delay

// -------------------------------------------------------------- profiles ----

/**
 * A profile is a preset over the settings the engine actually takes.
 *
 * All four preset to MASQUE. WireGuard is deliberately not behind a profile:
 * it uses a separate account and a separate set of endpoints, so the first
 * connect after switching has its own provisioning and its own scan to do.
 * That is a choice worth making knowingly, under Manual, rather than something
 * a friendly-sounding preset does on the user's behalf.
 */
enum class ConnectionProfile(
    // Resource ids rather than strings: an enum is built once, before there is
    // any composition to read resources from, and its labels have to be able to
    // change language along with everything else.
    @StringRes val label: Int,
    @StringRes val description: Int,
    @StringRes val tag: Int?,
    val scan: ScanStrategy?,
    val transport: TunnelProtocol?,
) {
    ADAPTIVE(
        R.string.profile_adaptive,
        R.string.works_on_most_networks_start_here,
        R.string.profile_recommended,
        ScanStrategy.BALANCED,
        TunnelProtocol.AUTO,
    ),
    PATCHY(
        R.string.patchy_signal,
        R.string.for_mobile_data_that_keeps_dropping,
        null,
        ScanStrategy.THOROUGH,
        TunnelProtocol.AUTO,
    ),
    STRICT(
        R.string.strict_network,
        R.string.for_wi_fi_that_blocks_a_lot,
        null,
        ScanStrategy.STEALTH,
        TunnelProtocol.H2,
    ),
    MANUAL(R.string.profile_manual, R.string.you_choose_every_setting_yourself, null, null, null),
    ;

    val icon: ImageVector
        get() = when (this) {
            ADAPTIVE -> AetherIcons.Sparkle
            PATCHY -> AetherIcons.Pulse
            STRICT -> AetherIcons.Lock
            MANUAL -> AetherIcons.Sliders
        }
}

fun AppSettings.activeProfile(): ConnectionProfile =
    ConnectionProfile.entries.firstOrNull {
        it.scan == scanStrategy && it.transport == transport
    } ?: ConnectionProfile.MANUAL

fun AppSettings.applyProfile(profile: ConnectionProfile): AppSettings =
    if (profile.scan == null || profile.transport == null) {
        this
    } else {
        copy(scanStrategy = profile.scan, transport = profile.transport)
    }

@Composable
fun AppSettings.endpointSummary(): String = when (endpointMode) {
    EndpointMode.AUTOMATIC -> stringResource(R.string.chosen_automatically)
    else -> EndpointAddress.normalize(customEndpoint)?.let {
        if (endpointMode == EndpointMode.CUSTOM_FIRST) it else stringResource(R.string.it_no_fallback, it)
    } ?: stringResource(R.string.specific_address_not_set_yet)
}

fun EngineStage.toConnectState(): ConnectState = when (this) {
    EngineStage.IDLE -> ConnectState.IDLE
    EngineStage.PREPARING, EngineStage.CONNECTING, EngineStage.STOPPING -> ConnectState.WORKING
    EngineStage.CONNECTED -> ConnectState.LIVE
    EngineStage.ERROR -> ConnectState.FAILED
}

/** The scrolling page body every screen sits in. */
@Composable
internal fun ScreenColumn(content: @Composable ColumnScopeAlias.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 26.dp)
            // Inside the scroll, so the keyboard adds room to scroll into rather
            // than shrinking the page. Without it the control below a field is
            // underneath the keyboard the field just opened -- which on the exit
            // chain is the button that saves what was typed.
            .imePadding(),
        content = content,
    )
}

// ------------------------------------------------------------------ home ----

/**
 * The carrier path, hop by hop, and how far each one has got.
 *
 * Only worth showing when there are two. With one carrier this would repeat
 * the card the user set it on; with two it is the one thing worth reading when
 * a session will not come up, because "it did not connect" does not say which
 * end to change.
 *
 * The arrow follows the layout direction rather than being drawn once and left
 * to point the wrong way in Persian, where the row itself is laid out from the
 * right and the first hop is the rightmost.
 */
@Composable
private fun CarrierPathRow(
    path: List<HopStatus>,
    modifier: Modifier = Modifier,
    // False for Automatic's attempts, which are alternatives rather than hops:
    // an arrow between them would say one dials through the next.
    ordered: Boolean = true,
) {
    val colors = AetherTheme.colors
    val arrow = if (LocalLayoutDirection.current == LayoutDirection.Rtl) "\u2190" else "\u2192"
    // The row is three-letter codes, arrows and symbols. Read out, that is
    // "A E T check mark"; spoken, each hop is its name and how far it got.
    val spoken = path.map { hop ->
        stringResource(
            when (hop.stage) {
                CarrierStage.CONNECTED -> R.string.a11y_hop_connected
                CarrierStage.FAILED -> R.string.a11y_hop_failed
                CarrierStage.CONNECTING -> R.string.a11y_hop_connecting
                CarrierStage.STOPPED -> R.string.a11y_hop_stopped
            },
            stringResource(hop.carrier.label),
        )
    }.joinToString(", ")
    Row(
        modifier = modifier.clearAndSetSemantics { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
    ) {
        path.forEachIndexed { index, hop ->
            if (index > 0 && ordered) {
                Text(arrow, style = AetherTheme.type.Label, color = colors.text3)
            }
            val tint = when (hop.stage) {
                CarrierStage.CONNECTED -> colors.signalLive
                CarrierStage.FAILED -> colors.signalFailed
                CarrierStage.CONNECTING -> colors.signalWorking
                CarrierStage.STOPPED -> colors.text3
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    hop.carrier.wireName.take(3).uppercase(),
                    style = AetherTheme.type.Label,
                    color = tint,
                )
                Text(
                    when (hop.stage) {
                        CarrierStage.CONNECTED -> "\u2713"
                        CarrierStage.FAILED -> "\u2715"
                        CarrierStage.CONNECTING -> "\u2026"
                        CarrierStage.STOPPED -> "\u00b7"
                    },
                    style = AetherTheme.type.Label,
                    color = tint,
                )
            }
        }
    }
}

@Composable
fun HomeScreen(
    settings: AppSettings,
    status: EngineStatus,
    addresses: AddressPair,
    traffic: TrafficSample,
    chainSelection: String?,
    chainAutomaticPick: String? = null,
    update: UpdateChecker.Available?,
    updateDownload: UpdateDownload,
    canInstallUpdate: Boolean,
    updatesInPlace: Boolean,
    onLiftBlock: () -> Unit,
    onOpenUpdate: (String) -> Unit,
    onDownloadUpdate: () -> Unit,
    onInstallUpdate: (File) -> Unit,
    onCancelUpdateDownload: () -> Unit,
    onDismissUpdate: () -> Unit,
    onToggleConnection: () -> Unit,
    onGoToRoutes: () -> Unit,
    onGoToEndpoint: () -> Unit,
    onGoToAdvanced: () -> Unit = {},
    methodSupport: MethodSheetSupport = MethodSheetSupport(),
    onGoToTraffic: () -> Unit,
    onGoToChain: () -> Unit = {},
    onOpenAdvancedGroup: (com.whitedns.whiteaesther.data.AdvancedGroup) -> Unit = {},
    onSettingsChange: (AppSettings) -> Unit = {},
    onGoToApps: () -> Unit = {},
    onGoToDiagnostics: () -> Unit = {},
    connectModifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val colors = AetherTheme.colors
    val state = status.stage.toConnectState()
    val configuration = LocalConfiguration.current
    var detailsExpanded by rememberSaveable { mutableStateOf(false) }
    var chooseMethod by rememberSaveable { mutableStateOf(false) }
    val television = LocalTvMode.current
    val changeMethod: () -> Unit = { if (television) onGoToRoutes() else { chooseMethod = true } }

    // Measured from the moment the service recorded, not from when this screen
    // first saw it, so rotating the device or returning to a recreated activity
    // does not restart a tunnel that has been up for an hour.
    var elapsed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(status.connectedAtMillis) {
        val since = status.connectedAtMillis
        if (since == null) {
            elapsed = 0
            return@LaunchedEffect
        }
        while (true) {
            elapsed = ((System.currentTimeMillis() - since) / 1000).coerceAtLeast(0)
            delay(1000)
        }
    }

    // How long Automatic has been looking, from the service's clock for the
    // same reason as above.
    var searching by remember { mutableLongStateOf(0L) }
    LaunchedEffect(status.searchStartedAtMillis) {
        val since = status.searchStartedAtMillis
        if (since == null) {
            searching = 0
            return@LaunchedEffect
        }
        while (true) {
            searching = ((System.currentTimeMillis() - since) / 1000).coerceAtLeast(0)
            delay(1000)
        }
    }

    ScreenColumn {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            ConnectOrb(
                state = state,
                modifier = connectModifier,
                diameter = when {
                    compact -> 210.dp
                    configuration.fontScale > 1.5f -> 256.dp
                    configuration.screenHeightDp < 600 -> 216.dp
                    else -> 240.dp
                },
                enabled = status.stage != EngineStage.STOPPING,
                caption = when (status.stage) {
                    EngineStage.IDLE -> stringResource(R.string.tap_to_connect)
                    EngineStage.PREPARING, EngineStage.CONNECTING -> stringResource(R.string.tap_to_cancel)
                    EngineStage.CONNECTED -> stringResource(R.string.tap_to_stop)
                    EngineStage.STOPPING -> stringResource(R.string.stage_stopping)
                    EngineStage.ERROR -> stringResource(R.string.tap_to_retry)
                },
                onClick = onToggleConnection,
            )
        }

        Column(
            Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                stringResource(when (status.stage) {
                    EngineStage.IDLE -> R.string.home_state_idle
                    EngineStage.PREPARING -> R.string.home_state_preparing
                    EngineStage.CONNECTING -> R.string.home_state_connecting
                    EngineStage.CONNECTED -> R.string.home_state_connected
                    EngineStage.STOPPING -> R.string.home_state_stopping
                    EngineStage.ERROR -> R.string.couldn_t_connect
                }),
                style = AetherTheme.type.RowTitle,
                color = when (state) {
                    ConnectState.LIVE -> colors.signalLive
                    ConnectState.FAILED -> colors.signalFailed
                    else -> colors.text2
                },
                // Spoken when it changes, so a TalkBack user hears "Connected"
                // or "Couldn't connect" without having to go looking for it.
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (status.stage == EngineStage.CONNECTED && status.connectedAtMillis != null) {
                Text(
                    String.format(java.util.Locale.ROOT, "%02d:%02d:%02d",
                        elapsed / 3600, (elapsed % 3600) / 60, elapsed % 60),
                    style = AetherTheme.type.Data, color = colors.text2,
                    modifier = Modifier.testTag("home-connected-for"),
                )
            }
            if (status.stage == EngineStage.CONNECTED && status.postQuantum != null) {
                PostQuantumIndicator(status.postQuantum)
            }
            if (status.path.size > 1) {
                CarrierPathRow(status.path)
            } else if (status.attempts.isNotEmpty() && status.stage != EngineStage.CONNECTED) {
                CarrierPathRow(status.attempts, ordered = false)
            }
            if (status.searchStartedAtMillis != null &&
                status.stage in setOf(EngineStage.PREPARING, EngineStage.CONNECTING)
            ) {
                Text(
                    stringResource(R.string.auto_searching_for,
                        String.format(java.util.Locale.ROOT, "%d:%02d", searching / 60, searching % 60)),
                    style = AetherTheme.type.Small, color = colors.text2,
                )
                Text(stringResource(R.string.auto_patience),
                    style = AetherTheme.type.Small, color = colors.text2,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
        HomeTrafficStrip(traffic, active = status.stage == EngineStage.CONNECTED, addresses = addresses)
        HomeConnectionControls(
            settings = settings, status = status,
            chooseMethod = chooseMethod, onChooseMethod = { chooseMethod = it },
            onSettingsChange = onSettingsChange, support = methodSupport, onOpenMethodPage = onGoToRoutes,
            onGoToAdvanced = onGoToAdvanced, onGoToChain = onGoToChain,
            chainSelection = chainSelection, chainAutomaticPick = chainAutomaticPick,
            onOpenAdvancedGroup = onOpenAdvancedGroup,
        )

        val attention = homeAttention(settings.forConnection(), status)
        if (attention != null) {
            if (attention.proxyAddress != null) {
                val context = androidx.compose.ui.platform.LocalContext.current
                ProxyModeNotice(address = attention.proxyAddress, onCopy = {
                    context.getSystemService(android.content.ClipboardManager::class.java)
                        ?.setPrimaryClip(android.content.ClipData.newPlainText("SOCKS5", attention.proxyAddress))
                })
            } else AttentionCard(
                tone = attention.tone,
                title = attention.title,
                body = attention.body,
                actions = attention.actions.map { (label, target) ->
                    label to {
                        when (target) {
                            AttentionTarget.ROUTES -> changeMethod()
                            AttentionTarget.ENDPOINT -> onGoToEndpoint()
                            AttentionTarget.TRAFFIC -> onGoToTraffic()
                            AttentionTarget.LOGS -> onGoToDiagnostics()
                        }
                    }
                },
            )
            Spacer(Modifier.height(12.dp))
        }

        // Only route out of a blocked phone. Reached from the notification
        // too, but a user who opens the app first should not have to find the
        // notification again to undo something the app is doing.
        if (status.message == stringResource(R.string.traffic_is_blocked)) {
            AetherCard {
                CardHead(
                    stringResource(R.string.traffic_is_blocked),
                    stringResource(R.string.nothing_reaches_the_internet_until_you_connect),
                )
                Box(Modifier.padding(11.dp)) {
                    OutlineButton(
                        text = stringResource(R.string.lift_the_block),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("lift-block-button"),
                        onClick = onLiftBlock,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        // Opens in place, so the arrow points down rather than off to a page.
        AetherCard {
            val interaction = remember { MutableInteractionSource() }
            val toggle = { detailsExpanded = !detailsExpanded }
            val detailsState = stringResource(if (detailsExpanded) R.string.a11y_expanded else R.string.a11y_collapsed)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .tvControllerActivation(onClick = toggle)
                    .clickable(interaction, LocalIndication.current, role = Role.Button, onClick = toggle)
                    .semantics { stateDescription = detailsState }
                    .controllerFocus(interaction, RoundedCornerShape(8.dp)).testTag("home-details-toggle")
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.home_details), style = AetherTheme.type.RowTitle, color = colors.text)
                    Text(stringResource(R.string.home_details_summary), style = AetherTheme.type.Small, color = colors.text2)
                }
                Icon(AetherIcons.ChevronDown, null,
                    Modifier.size(20.dp).rotate(if (detailsExpanded) 180f else 0f), colors.text2)
            }
        }
        if (detailsExpanded) {
            Spacer(Modifier.height(12.dp))
            if (status.stage == EngineStage.CONNECTED || addresses.real != null) {
                AetherCard(
                    modifier = Modifier.testTag("home-address"),
                    tvFocusable = true,
                ) {
                    CardHead(stringResource(R.string.your_address))
                    Spacer(Modifier.height(6.dp))
                    FactRow(
                        stringResource(R.string.without_the_tunnel),
                        // Absent until the app has been open while disconnected:
                        // reading it during a session would send the real address
                        // out past the thing hiding it.
                        addresses.real ?: stringResource(R.string.not_measured_yet),
                        mono = addresses.real != null,
                    )
                    Divider()
                    val viaChain = settings.chainForService().enabled
                    FactRow(
                        stringResource(R.string.seen_by_websites),
                        when {
                            status.stage != EngineStage.CONNECTED -> stringResource(R.string.not_connected_3)
                            // Measured through mihomo's probe listener when a chain runs.
                            addresses.tunnel != null -> addresses.tunnel
                            viaChain -> chainSelection ?: stringResource(R.string.your_exit_chain_node)
                            else -> stringResource(R.string.fact_checking)
                        },
                        mono = !viaChain && addresses.tunnel != null,
                    )
                    if (viaChain) {
                        Text(
                            stringResource(R.string.traffic_leaves_through_your_exit_chain_so),
                            style = AetherTheme.type.Small,
                            color = colors.text3,
                            modifier = Modifier.padding(horizontal = 15.dp, vertical = 11.dp),
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            if (status.stage == EngineStage.CONNECTED || traffic.received > 0 || traffic.sent > 0) {
                AetherCard(
                    modifier = Modifier.testTag("home-session"),
                    tvFocusable = true,
                ) {
                    CardHead(stringResource(R.string.this_session))
                    Spacer(Modifier.height(6.dp))
                    if (!traffic.supported) {
                        Text(
                            stringResource(R.string.this_phone_does_not_keep_per_app),
                            style = AetherTheme.type.Small,
                            color = colors.text2,
                            modifier = Modifier.padding(horizontal = 15.dp, vertical = 11.dp),
                        )
                    } else {
                        // Totals only: the live rates are already under the connect button.
                        FactRow(stringResource(R.string.download), formatBytes(traffic.received), mono = true)
                        Divider()
                        FactRow(stringResource(R.string.upload), formatBytes(traffic.sent), mono = true)
                        Divider()
                        Text(
                            stringResource(R.string.measured_on_the_encrypted_side_which_is),
                            style = AetherTheme.type.Small,
                            color = colors.text3,
                            modifier = Modifier.padding(horizontal = 15.dp, vertical = 11.dp),
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            // Transport, gateway, profile and endpoint describe Aether; under Psiphon,
            // Tor or a standalone method they would be stale values that look live.
            val engineFacts = settings.engineSettingsApply
            val connected = status.stage == EngineStage.CONNECTED
            if (connected || engineFacts) {
                AetherCard(
                    modifier = Modifier.testTag("home-connection-details"),
                    tvFocusable = true,
                ) {
                    if (connected) {
                        // No coverage or proxy address here: the VPN/Proxy switch and the
                        // proxy card on this screen already show both.
                        if (engineFacts) {
                            FactRow(stringResource(R.string.home_requested_transport), stringResource(settings.transport.label))
                            Divider()
                            FactRow(stringResource(R.string.fact_gateway), status.peer ?: stringResource(R.string.fact_negotiating), mono = true)
                            Divider()
                        }
                        FactRow(stringResource(R.string.fact_addresses), stringResource(settings.addresses.label))
                    } else {
                        FactRow(stringResource(R.string.profile), stringResource(settings.activeProfile().label))
                        Divider()
                        FactRow(
                            stringResource(R.string.endpoint),
                            settings.endpointSummary(),
                            mono = settings.endpointMode != EndpointMode.AUTOMATIC,
                        )
                    }
                }
                if (engineFacts) Note(stringResource(R.string.home_details_note))
            }
            // Connected, the method row and the status under the button already say this.
            if (status.message.isNotBlank() && !connected) {
                AetherCard {
                    CardHead(stringResource(R.string.home_engine_message))
                    Text(status.message, style = AetherTheme.type.Small, color = colors.text2,
                        modifier = Modifier.padding(16.dp))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        if (update != null) {
            AetherCard {
                CardHead(
                    stringResource(R.string.version_update_version_is_out, update.version),
                    stringResource(R.string.you_are_on_com_whitedns_whiteaesther_buildconfig, com.whitedns.whiteaesther.BuildConfig.VERSION_NAME),
                )
                Column(
                    Modifier.padding(11.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Only the whole-device tunnel carries the download, so
                    // everywhere else this stays what it always was: a link to
                    // the release page. The explanation is shown only where it
                    // is true -- an F-Droid build never downloads its own
                    // update, and telling those users to change their coverage
                    // would send them looking for a switch that changes nothing.
                    val ready = updateDownload as? UpdateDownload.Ready
                    val running = updateDownload as? UpdateDownload.Running
                    (updateDownload as? UpdateDownload.Failed)?.let { failed ->
                        Text(
                            text = failed.reason,
                            style = AetherTheme.type.Small,
                            color = colors.signalFailed,
                            modifier = Modifier.testTag("update-failure"),
                        )
                    }
                    when {
                        ready != null -> PrimaryButton(
                            text = stringResource(R.string.install_the_update),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("update-install-button"),
                            onClick = { onInstallUpdate(ready.apk) },
                        )

                        running != null -> {
                            Text(
                                text = if (running.total > 0) {
                                    stringResource(
                                        R.string.downloading_update,
                                        formatBytes(running.done),
                                        formatBytes(running.total),
                                    )
                                } else {
                                    stringResource(R.string.preparing_the_download)
                                },
                                style = AetherTheme.type.Small,
                                color = colors.text2,
                                modifier = Modifier.testTag("update-progress"),
                            )
                            OutlineButton(
                                text = stringResource(R.string.cancel_the_download),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("update-cancel-button"),
                                onClick = onCancelUpdateDownload,
                            )
                        }

                        canInstallUpdate -> PrimaryButton(
                            text = stringResource(R.string.download_and_install),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("update-download-button"),
                            onClick = onDownloadUpdate,
                        )

                        updatesInPlace -> Text(
                            text = stringResource(R.string.update_downloads_whole_device_only),
                            style = AetherTheme.type.Small,
                            color = colors.text2,
                        )
                    }
                    if (running == null) {
                        val open = if (ready == null && canInstallUpdate) {
                            R.string.open_the_download_page_instead
                        } else {
                            R.string.open_the_download_page
                        }
                        val modifier = Modifier.fillMaxWidth().testTag("update-open-button")
                        if (canInstallUpdate || ready != null) {
                            OutlineButton(
                                text = stringResource(open),
                                modifier = modifier,
                                onClick = { onOpenUpdate(update.url) },
                            )
                        } else {
                            PrimaryButton(
                                text = stringResource(open),
                                modifier = modifier,
                                onClick = { onOpenUpdate(update.url) },
                            )
                        }
                        OutlineButton(
                            text = stringResource(R.string.not_now),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("update-dismiss-button"),
                            onClick = onDismissUpdate,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }

    }
}

@Composable
private fun PostQuantumIndicator(active: Boolean) {
    val colors = AetherTheme.colors
    val tone = if (!active) colors.text2 else if (colors.isDark) Color(0xFFF4CC7A) else Color(0xFF795000)
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.padding(top = 4.dp).testTag("home-post-quantum")
            .background(tone.copy(alpha = 0.08f), shape)
            .border(1.dp, tone.copy(alpha = 0.24f), shape)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
    ) {
        Icon(if (active) AetherIcons.ShieldCheck else AetherIcons.Shield, null, Modifier.size(15.dp), tint = tone)
        Text(
            stringResource(if (active) R.string.home_post_quantum else R.string.home_post_quantum_inactive),
            style = AetherTheme.type.Small.copy(fontWeight = FontWeight.Medium),
            color = tone,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

private enum class AttentionTarget { ROUTES, ENDPOINT, TRAFFIC, LOGS }

private data class Attention(
    val tone: Color,
    val title: String,
    val body: String,
    val actions: List<Pair<String, AttentionTarget>>,
    val proxyAddress: String? = null,
)

@Composable
private fun homeAttention(settings: AppSettings, status: EngineStatus): Attention? {
    val colors = AetherTheme.colors
    val validationError = settings.endpointValidationError()
    // peerFallback lets the engine discard a pinned address and scan instead.
    // It reports the peer it settled on, so the substitution is visible in the
    // facts -- but silently, which reads as the setting being ignored.
    val pinned = if (settings.endpointMode != EndpointMode.AUTOMATIC) {
        EndpointAddress.normalize(settings.customEndpoint)
    } else {
        null
    }
    val substituted = status.stage == EngineStage.CONNECTED &&
        pinned != null && status.peer != null && status.peer != pinned
    val retrying = status.stage == EngineStage.CONNECTING && status.message.contains("retry")
    return when {
        substituted -> Attention(
            tone = colors.cyan,
            title = stringResource(R.string.connected_to_a_different_endpoint),
            body = stringResource(R.string.fallback_substituted, pinned, status.peer.orEmpty()),
            actions = listOf(stringResource(R.string.endpoint_settings) to AttentionTarget.ENDPOINT),
        )
        // The service retries a failed session forever on a fixed delay. Without
        // saying so, an endless spinner looks the same as normal progress.
        retrying -> Attention(
            tone = colors.signalWorking,
            title = stringResource(R.string.the_engine_keeps_retrying),
            body = stringResource(R.string.home_retrying_help),
            actions = listOf(stringResource(R.string.home_view_logs) to AttentionTarget.LOGS),
        )
        status.stage == EngineStage.ERROR -> Attention(
            tone = colors.signalFailed,
            title = stringResource(R.string.the_last_attempt_failed),
            body = stringResource(R.string.home_error_help),
            actions = listOf(
                stringResource(R.string.home_try_another_way) to AttentionTarget.ROUTES,
                stringResource(R.string.home_report_problem) to AttentionTarget.LOGS,
            ),
        )
        validationError != null -> Attention(
            tone = colors.signalWorking,
            title = stringResource(R.string.endpoint_address_is_incomplete),
            body = stringResource(validationError),
            actions = listOf(stringResource(R.string.finish_setting_it) to AttentionTarget.ENDPOINT),
        )
        // Ranked above the quieter warnings below because the consequence is the
        // same as not being connected, for every app outside the rule -- and
        // nothing else on this screen would tell the user that.
        settings.coverageIsRestricted() -> Attention(
            tone = colors.cyan,
            title = stringResource(R.string.only_some_apps_are_going_through),
            body = stringResource(R.string.home_limited_apps_help, settings.coverageSummary()),
            actions = listOf(stringResource(R.string.change_which_apps) to AttentionTarget.TRAFFIC),
        )
        settings.mode == EngineMode.PROXY -> Attention(
            tone = colors.cyan,
            title = stringResource(R.string.proxy_only_apps_are_not_routed_for),
            body = stringResource(R.string.proxy_needs_pointing),
            actions = emptyList(),
            // The wildcard used for LAN binding is not an address a local app can dial.
            proxyAddress = "127.0.0.1:${settings.proxyPort}",
        )
        settings.endpointMode == EndpointMode.CUSTOM_ONLY -> Attention(
            tone = colors.signalWorking,
            title = stringResource(R.string.fallback_is_off),
            body = stringResource(R.string.only_the_address_you_pinned_will_be),
            actions = listOf(stringResource(R.string.change_this) to AttentionTarget.ENDPOINT),
        )
        else -> null
    }
}

/** The local proxy is a supported connection mode, with an address apps can use. */
@Composable
internal fun ProxyModeNotice(address: String, onCopy: () -> Unit, modifier: Modifier = Modifier) {
    val colors = AetherTheme.colors
    var copied by remember(address) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) { delay(2_000); copied = false }
    }
    AetherCard(modifier.testTag("home-proxy-notice")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Icon(AetherIcons.Proxy, null, Modifier.size(19.dp), colors.brand)
                Text(stringResource(R.string.proxy_only_apps_are_not_routed_for),
                    style = AetherTheme.type.RowTitle, color = colors.text)
            }
            Text(stringResource(R.string.proxy_needs_pointing),
                style = AetherTheme.type.Small, color = colors.text2)
            androidx.compose.runtime.CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.ink3)
                        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f).padding(vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("SOCKS5 · HTTP", style = AetherTheme.type.Label, color = colors.text2)
                        androidx.compose.foundation.text.selection.SelectionContainer {
                            Text(address, modifier = Modifier.testTag("proxy-listener-address"),
                                style = AetherTheme.type.Data.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
                                color = colors.text)
                        }
                    }
                    val interaction = remember { MutableInteractionSource() }
                    val copyShape = RoundedCornerShape(10.dp)
                    Box(
                        Modifier.size(48.dp).clip(copyShape)
                            .tvControllerActivation { onCopy(); copied = true }
                            .clickable(interaction, LocalIndication.current, role = Role.Button) { onCopy(); copied = true }
                            .controllerFocus(interaction, copyShape)
                            .testTag("proxy-copy-address"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(if (copied) AetherIcons.Check else AetherIcons.Copy,
                            stringResource(if (copied) R.string.proxy_address_copied else R.string.copy_proxy_address),
                            Modifier.size(20.dp), if (copied) colors.brand else colors.text2)
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- routes ----

@Composable
/**
 * A two-letter code as a country name, in the language of [locale].
 *
 * From the platform, not a table of our own: Android already has every name in
 * every language it supports, and a table here would be one more thing to
 * translate and to let go stale.
 *
 * The locale is passed in rather than read from Locale.getDefault(), which does
 * not recompose when the language changes -- and this app changes its own
 * language from a setting, so the names would keep the language the screen was
 * first drawn in.
 */
internal fun countryName(code: String, locale: java.util.Locale): String =
    java.util.Locale.Builder().setRegion(code).build()
        .getDisplayCountry(locale)
        .ifBlank { code.uppercase() }

/** What each carrier is, in the one sentence the card has room for. */
@Composable
private fun carrierDetail(carrier: Carrier): String = when (carrier) {
    Carrier.AETHER -> stringResource(R.string.carrier_aether_detail)
    Carrier.PSIPHON -> stringResource(R.string.carrier_psiphon_detail)
    Carrier.TOR -> stringResource(R.string.carrier_tor_detail)
    Carrier.WORKER -> stringResource(R.string.carrier_worker_detail)
    Carrier.PROXY -> stringResource(R.string.carrier_proxy_detail)
}

/** How Tor reaches its network, shown inside Tor's card in the method sheet. */
@Composable
internal fun TorBridgeSettings(
    settings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit,
    support: MethodSheetSupport,
) {
    val onFetchBridges = support.onFetchBridges
    val bridgesFetching = support.bridgesFetching
    val bridgesMessage = support.bridgesMessage
    // Held locally so typing is not fought by the settings flow round-tripping
    // through DataStore, and refreshed when something else writes them -- which
    // is what the fetch button does.
    var bridgeText by rememberSaveable(settings.torBridges) { mutableStateOf(settings.torBridges) }
    var bridgeCountry by rememberSaveable(support.detectedCountry) {
        mutableStateOf(support.detectedCountry.uppercase())
    }
    Column {
        Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            TorBridge.entries.forEach { bridge ->
                OptionRow(
                    code = null,
                    title = stringResource(bridge.label),
                    subtitle = when (bridge) {
                        TorBridge.NONE -> stringResource(R.string.tor_bridge_none_detail)
                        TorBridge.OBFS4 -> stringResource(R.string.tor_bridge_obfs4_detail)
                        TorBridge.SNOWFLAKE -> stringResource(R.string.tor_bridge_snowflake_detail)
                        TorBridge.CUSTOM -> stringResource(R.string.tor_bridge_custom_detail)
                    },
                    selected = settings.torBridge == bridge,
                    onClick = { onSettingsChange(settings.copy(torBridge = bridge)) },
                )
            }
        }

        if (settings.torBridge == TorBridge.CUSTOM) {
            Divider()
            Column(Modifier.padding(15.dp)) {
                // What the user has, before what they can do about it.
                // A button above a field they have not filled in reads
                // as the only way to fill it, and pasting is the way
                // that works when the fetch cannot reach anything.
                Text(
                    TorBridges.summarise(settings.torBridges)
                        ?.let { stringResource(R.string.tor_bridges_have, it) }
                        ?: stringResource(R.string.tor_bridges_none_yet),
                    style = AetherTheme.type.Data,
                    color = AetherTheme.colors.text2,
                )
                Spacer(Modifier.height(10.dp))
                PrimaryButton(
                    text = if (bridgesFetching) {
                        stringResource(R.string.tor_bridges_fetching)
                    } else {
                        stringResource(R.string.tor_bridges_fetch)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("fetch-bridges-button"),
                    enabled = !bridgesFetching,
                    onClick = { onFetchBridges(bridgeCountry) },
                )
                Spacer(Modifier.height(8.dp))
                // Shown so it can be corrected. The country comes from
                // the network operator, which is right for somebody at
                // home and wrong for somebody asking on behalf of a
                // place they are not -- and Tor answers per country, so
                // asking as the wrong one gets a correct answer to the
                // wrong question.
                OutlinedTextField(
                    value = bridgeCountry,
                    onValueChange = { bridgeCountry = it.take(2).uppercase() },
                    label = { Text(stringResource(R.string.tor_bridges_country)) },
                    singleLine = true,
                    textStyle = AetherTheme.type.Data.copy(color = AetherTheme.colors.text),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("bridge-country-field"),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = AetherTheme.colors.ink1,
                        unfocusedContainerColor = AetherTheme.colors.ink1,
                    ),
                )
                bridgesMessage?.let { message ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        message.text,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = AetherTheme.type.Data,
                        // Red is for a fault. Tor having no
                        // recommendation for a country is Tor saying
                        // the network needs no help, which is true of
                        // most of the world.
                        color = if (message.isError) {
                            AetherTheme.colors.signalFailed
                        } else {
                            AetherTheme.colors.text2
                        },
                    )
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = bridgeText,
                    onValueChange = {
                        bridgeText = it
                        onSettingsChange(settings.copy(torBridges = it))
                    },
                    label = { Text(stringResource(R.string.tor_bridges_field)) },
                    placeholder = { Text(stringResource(R.string.tor_bridges_hint)) },
                    textStyle = AetherTheme.type.Data.copy(color = AetherTheme.colors.text),
                    minLines = 3,
                    maxLines = 8,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tor-bridges-field"),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = AetherTheme.colors.ink1,
                        unfocusedContainerColor = AetherTheme.colors.ink1,
                    ),
                )
                Spacer(Modifier.height(8.dp))
                Note(stringResource(R.string.tor_bridges_where))
            }
        }

    }
}

/**
 * Settings > Advanced > Two hops: a second carrier after the one chosen on the
 * connect screen. The first hop is shown, not offered again.
 */
@Composable
fun TwoHopScreen(
    settings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit,
    psiphonRegions: List<String> = emptyList(),
    onBack: (() -> Unit)? = null,
) {
    ScreenColumn {
        CrumbBar(stringResource(R.string.advanced), onBack = onBack)
        PageTitle(stringResource(R.string.home_multi_hop), stringResource(R.string.carrier_subtitle))
        if (settings.automaticCarrier || settings.carrier.isStandalone) {
            Note(stringResource(R.string.two_hop_needs_method), Modifier.testTag("two-hop-needs-method"))
            return@ScreenColumn
        }
        AetherCard {
            FactRow(stringResource(R.string.carrier_first), stringResource(settings.carrier.label))
            Text(
                stringResource(R.string.two_hop_first_hint),
                style = AetherTheme.type.Small,
                color = AetherTheme.colors.text2,
                modifier = Modifier.padding(horizontal = 15.dp).padding(bottom = 11.dp),
            )
            Divider()
            Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                SectionLabel(
                    stringResource(R.string.carrier_then),
                    Modifier.padding(start = 4.dp, bottom = 4.dp),
                )
                OptionRow(
                    code = null,
                    title = stringResource(R.string.carrier_second_none),
                    subtitle = stringResource(R.string.carrier_second_none_detail),
                    selected = settings.secondCarrier == null,
                    onClick = { onSettingsChange(settings.copy(secondCarrier = null)) },
                )
                Carrier.entries.filter { it != settings.carrier && !it.isStandalone }.forEach { carrier ->
                    OptionRow(
                        code = carrier.wireName.take(3).uppercase(),
                        title = stringResource(carrier.label),
                        subtitle = carrierDetail(carrier),
                        selected = settings.secondCarrier == carrier,
                        tag = "carrier-second-${carrier.wireName}",
                        onClick = { onSettingsChange(settings.copy(secondCarrier = carrier)) },
                    )
                }
            }

            // One tap, because trying the other order is the whole point of
            // offering two. Behind two menus nobody tries it.
            val second = settings.secondCarrier
            if (second != null) {
                OutlineButton(
                    text = stringResource(R.string.carrier_swap),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 13.dp, vertical = 2.dp),
                    icon = AetherIcons.Traffic,
                    onClick = {
                        onSettingsChange(
                            settings.copy(carrier = second, secondCarrier = settings.carrier),
                        )
                    },
                )
            }

            // Said here rather than left for the user to discover at connect
            // time: Aether behind something else cannot use the transports
            // that are datagrams, so the protocol on the Aether page is not
            // what this session will run. Padded to the card's own inset;
            // Note adds only 2dp of its own.
            if (second?.usesEngine == true) {
                Note(stringResource(R.string.carrier_chain_h2_note), Modifier.padding(horizontal = 13.dp))
            }
            if (second == Carrier.TOR && settings.torBridge == TorBridge.SNOWFLAKE) {
                Note(
                    stringResource(R.string.carrier_chain_snowflake_note),
                    Modifier.padding(horizontal = 13.dp),
                )
            }
            // The method sheet offers the country only for Psiphon alone, yet
            // the region applies on either hop, so it is set here in a chain.
            if (second != null && Carrier.PSIPHON in settings.carrierPath) {
                Divider()
                Column(Modifier.padding(13.dp).testTag("two-hop-psiphon-countries")) {
                    PsiphonCountries(settings, psiphonRegions, onSettingsChange)
                }
            }
        }
    }
}

/**
 * Settings > Advanced > Aether: everything that shapes an Aether session.
 * Under another carrier the page says so once instead of every card repeating it.
 */
@Composable
fun ProtocolScreen(
    settings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit,
    onGoToEndpoint: () -> Unit,
    onGoToStealth: () -> Unit,
    endpointModifier: Modifier = Modifier,
    stealthModifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    ScreenColumn {
        CrumbBar(stringResource(R.string.advanced), onBack = onBack)
        PageTitle(stringResource(R.string.carrier_aether), stringResource(R.string.advanced_aether_detail))
        if (!settings.engineSettingsApply) {
            Note(stringResource(R.string.carrier_not_engine_note), Modifier.testTag("protocol-not-in-use"))
            Spacer(Modifier.height(8.dp))
        }
        AetherCard {
            RowCard(
                icon = AetherIcons.Pin,
                title = stringResource(R.string.endpoint),
                subtitle = settings.endpointSummary(),
                iconTint = AetherTheme.colors.cyan,
                modifier = endpointModifier.testTag("routes-endpoint"),
                onClick = onGoToEndpoint,
            )
            Divider()
            RowCard(
                icon = AetherIcons.Lock,
                title = stringResource(R.string.advanced_stealth),
                subtitle = stringResource(R.string.advanced_stealth_detail),
                iconTint = AetherTheme.colors.cyan,
                modifier = stealthModifier.testTag("aether-stealth"),
                onClick = onGoToStealth,
            )
        }
        Spacer(Modifier.height(12.dp))
        AetherCard {
            CardHead(stringResource(R.string.protocol), stringResource(R.string.tried_first_on_every_connect_the_profile))
            Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TunnelProtocol.entries.forEach { transport ->
                    OptionRow(
                        code = transport.wireName.uppercase(),
                        title = stringResource(transport.label),
                        subtitle = when (transport) {
                            TunnelProtocol.AUTO ->
                                stringResource(R.string.finds_what_this_network_allows_and_remembers)
                            TunnelProtocol.H3 -> stringResource(R.string.quic_faster_where_udp_gets_through)
                            TunnelProtocol.H2 -> stringResource(R.string.tcp_survives_networks_that_block_udp)
                            // Its own account and its own endpoints, so a
                            // failed MASQUE retry never lands here and the
                            // first connect has a scan of its own to do.
                            TunnelProtocol.WIREGUARD -> stringResource(R.string.udp_with_an_obfuscation_sweep_separate_identity)
                            // Two WARP tunnels, the inner handshaking
                            // through the outer, so what an observer sees is
                            // one session carrying opaque UDP.
                            TunnelProtocol.WARP_IN_WARP -> stringResource(R.string.nested_tunnel_slower_harder_to_classify)
                            // Two MASQUE hops rather than two WARP ones, so
                            // it looks like ordinary HTTPS from outside
                            // while a single MASQUE session no longer does.
                            TunnelProtocol.MASQUE_IN_MASQUE -> stringResource(R.string.two_masque_hops_where_one_is_recognised)
                            TunnelProtocol.WIREGUARD_OVER_MASQUE -> stringResource(R.string.warp_wireguard_carried_inside_masque)
                        },
                        selected = settings.transport == transport,
                        onClick = { onSettingsChange(settings.copy(transport = transport)) },
                    )
                }
            }
            // The family, not whether a retry can substitute it. Automatic
            // cannot be substituted either, but it is not a UDP tunnel --
            // saying so would warn about a limitation it does not have.
            if (settings.transport.endpointFamily == EndpointFamily.WARP) {
                Note(
                    stringResource(R.string.settings_transport_label_runs_over_udp_on, settings.transport.label),
                )
            }
            CardHead(stringResource(R.string.discovery_depth), stringResource(R.string.how_hard_to_search_for_a_route))
            Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ScanStrategy.entries.forEachIndexed { index, strategy ->
                    OptionRow(
                        code = (index + 1).toString(),
                        title = stringResource(strategy.label),
                        subtitle = when (strategy) {
                            ScanStrategy.TURBO -> stringResource(R.string.fastest_fewest_endpoints_tested)
                            ScanStrategy.BALANCED -> stringResource(R.string.default_a_good_result_in_a_few)
                            ScanStrategy.THOROUGH -> stringResource(R.string.tests_more_endpoints_before_choosing)
                            ScanStrategy.STEALTH -> stringResource(R.string.quieter_probing_on_watchful_networks)
                            ScanStrategy.VERIFIED -> stringResource(R.string.scan_verified_description)
                            ScanStrategy.IRONCLAD -> stringResource(R.string.slowest_and_most_stubborn)
                        },
                        selected = settings.scanStrategy == strategy,
                        onClick = { onSettingsChange(settings.copy(scanStrategy = strategy)) },
                    )
                }
            }
        }
    }
}

// -------------------------------------------------------------- endpoint ----

@Composable
fun EndpointScreen(
    settings: AppSettings,
    status: EngineStatus,
    scannerState: EndpointScannerState,
    onSettingsChange: (AppSettings) -> Unit,
    onScanEndpoints: (AppSettings) -> Unit,
    onTestEndpoint: (AppSettings) -> Unit,
    onResetEndpoint: (AppSettings) -> Unit,
    onCancelEndpointScan: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = AetherTheme.colors
    val custom = settings.endpointMode != EndpointMode.AUTOMATIC
    var endpointText by rememberSaveable { mutableStateOf(settings.customEndpoint) }
    var focused by remember { mutableStateOf(false) }
    val endpointInteraction = remember { MutableInteractionSource() }
    LaunchedEffect(settings.customEndpoint) {
        if (!focused && settings.customEndpoint != endpointText) endpointText = settings.customEndpoint
    }
    val normalized = EndpointAddress.normalize(endpointText)
    val engineBusy = status.stage !in setOf(EngineStage.IDLE, EngineStage.ERROR)

    ScreenColumn {
        CrumbBar(stringResource(R.string.routes_endpoint), onBack = onBack)
        PageTitle(stringResource(R.string.where_it_connects_to), stringResource(R.string.leave_this_automatic_unless_someone_gave_you))

        settings.endpointProtocolMismatch()?.let { pinnedFor ->
            // Without this the connect fails with a message about the address,
            // which reads as a bad address rather than the right address for a
            // protocol that is no longer selected.
            AttentionCard(
                tone = colors.signalFailed,
                title = stringResource(R.string.this_address_is_not_for_settings_transport, settings.transport.label),
                body = stringResource(R.string.pinned_for_other_protocol, stringResource(pinnedFor.label)),
                actions = listOf(
                    stringResource(R.string.use_automatic) to {
                        onSettingsChange(
                            settings.withoutPinnedEndpoint(),
                        )
                    },
                ),
            )
            Spacer(Modifier.height(12.dp))
        }

        AetherCard {
            Box(Modifier.padding(11.dp)) {
                SegGroup(
                    options = listOf(false, true),
                    selected = custom,
                    label = { if (it) stringResource(R.string.specific_address) else "Automatic" },
                    onSelect = { wantCustom ->
                        onSettingsChange(
                            settings.copy(
                                endpointMode = if (wantCustom) EndpointMode.CUSTOM_FIRST else EndpointMode.AUTOMATIC,
                            ),
                        )
                    },
                )
            }
            if (custom) {
                Column(Modifier.padding(horizontal = 15.dp)) {
                    SectionLabel(stringResource(R.string.address))
                    Spacer(Modifier.height(7.dp))
                    OutlinedTextField(
                        value = endpointText,
                        onValueChange = { value ->
                            endpointText = value.take(96)
                            onSettingsChange(
                                settings.copy(
                                    customEndpoint = endpointText,
                                    customEndpointProtocol = settings.transport,
                                ),
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .tvTextFieldSupport(endpointInteraction)
                            .onFocusChanged { focused = it.isFocused }
                            .testTag("custom-endpoint-field"),
                        interactionSource = endpointInteraction,
                        placeholder = { Text("162.159.197.3:443", style = AetherTheme.type.Data, color = colors.text3) },
                        textStyle = AetherTheme.type.Data.copy(color = colors.text),
                        supportingText = {
                            Text(
                                when {
                                    endpointText.isBlank() -> stringResource(R.string.endpoint_example)
                                    normalized != null -> stringResource(R.string.valid_address)
                                    else -> stringResource(R.string.needs_an_ip_and_a_port)
                                },
                                style = AetherTheme.type.Small,
                            )
                        },
                        isError = endpointText.isNotBlank() && normalized == null,
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = colors.ink1,
                            unfocusedContainerColor = colors.ink1,
                            errorContainerColor = colors.ink1,
                        ),
                    )
                }
                Divider(Modifier.padding(top = 6.dp))
                ToggleSettingRow(
                    title = stringResource(R.string.fall_back_automatically),
                    subtitle = stringResource(R.string.if_this_address_stops_working_search_for),
                    checked = settings.endpointMode == EndpointMode.CUSTOM_FIRST,
                    onCheckedChange = {
                        onSettingsChange(
                            settings.copy(
                                endpointMode = if (it) EndpointMode.CUSTOM_FIRST else EndpointMode.CUSTOM_ONLY,
                            ),
                        )
                    },
                    modifier = Modifier.testTag("endpoint-fallback-switch"),
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            OutlineButton(
                text = if (scannerState.operation == EndpointOperation.TESTING) stringResource(R.string.testing_ellipsis) else stringResource(R.string.test_this_one),
                modifier = Modifier.weight(1f),
                enabled = custom && normalized != null && scannerState.operation == null && !engineBusy,
                onClick = { onTestEndpoint(settings.copy(customEndpoint = endpointText)) },
            )
            PrimaryButton(
                text = when (scannerState.operation) {
                    EndpointOperation.SCANNING -> stringResource(R.string.stop)
                    EndpointOperation.CANCELLING -> stringResource(R.string.stopping_ellipsis)
                    else -> stringResource(R.string.find_endpoints)
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag("scan-endpoints-button"),
                enabled = (scannerState.operation == null && !engineBusy) ||
                    scannerState.operation == EndpointOperation.SCANNING,
                onClick = {
                    if (scannerState.operation == EndpointOperation.SCANNING) {
                        onCancelEndpointScan()
                    } else {
                        onScanEndpoints(settings)
                    }
                },
            )
        }

        // Separate from "Find endpoints" above, which searches while leaving a
        // pinned address in place. This drops the pin first, so a phone that
        // keeps returning to an address that no longer answers has a way out
        // that does not involve clearing the field by hand and knowing to.
        Spacer(Modifier.height(9.dp))
        OutlineButton(
            text = stringResource(R.string.forget_and_search_again),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("reset-endpoint-button"),
            enabled = scannerState.operation == null && !engineBusy,
            onClick = {
                endpointText = ""
                onResetEndpoint(settings)
            },
        )

        Spacer(Modifier.height(12.dp))
        AetherCard {
            Column(Modifier.padding(horizontal = 15.dp, vertical = 13.dp)) {
                SectionLabel(stringResource(R.string.endpoints_that_worked))
                Spacer(Modifier.height(4.dp))
                Text(
                    scannerState.error
                        ?: scannerState.message
                        ?: stringResource(R.string.not_searched_yet),
                    style = AetherTheme.type.Data,
                    color = if (scannerState.error != null) colors.signalFailed else colors.text2,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                scannerState.discovery?.let { progress ->
                    Spacer(Modifier.height(8.dp))
                    if (scannerState.operation != null) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = colors.brand)
                        Spacer(Modifier.height(8.dp))
                    }
                    Text(
                        stringResource(R.string.scan_progress_counts, progress.completed, progress.total, progress.elapsedSeconds),
                        style = AetherTheme.type.Small, color = colors.text3,
                    )
                    progress.profile?.let { profile ->
                        Text(
                            stringResource(R.string.scan_profile_details, stringResource(profile.transport.label),
                                stringResource(if (profile.fragmentTls) R.string.scan_on else R.string.scan_off),
                                stringResource(if (profile.encryptedHello) R.string.scan_on else R.string.scan_off)),
                            style = AetherTheme.type.Small, color = colors.text3,
                        )
                    }
                    if (progress.diagnostics.isNotEmpty() || progress.failureSummary.isNotBlank()) {
                        var details by rememberSaveable { mutableStateOf(false) }
                        Spacer(Modifier.height(8.dp))
                        OutlineButton(text = stringResource(R.string.scan_details), onClick = { details = !details })
                        if (details) {
                            if (progress.failureSummary.isNotBlank()) Text(
                                progress.failureSummary, style = AetherTheme.type.Small, color = colors.text3,
                            )
                            progress.diagnostics.forEach { diagnostic ->
                                Text(diagnostic, style = AetherTheme.type.Small, color = colors.text3)
                            }
                        }
                    }
                }
            }
            scannerState.results.forEach { result ->
                Divider()
                val selected = custom && normalized == result.peer &&
                    (result.profile == null || result.profile == EndpointProbeProfile.from(settings))
                val interaction = remember(result.peer, result.profile) { MutableInteractionSource() }
                val shape = RoundedCornerShape(14.dp)
                val selectResult = {
                    endpointText = result.peer
                    onSettingsChange(
                        result.applyTo(settings),
                    )
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(if (selected) colors.brand.copy(alpha = 0.08f) else Color.Transparent)
                        .tvControllerActivation(onClick = { if (scannerState.operation == null) selectResult() })
                        .selectable(
                            selected = selected,
                            interactionSource = interaction,
                            indication = LocalIndication.current,
                            enabled = scannerState.operation == null,
                            role = Role.RadioButton,
                            onClick = selectResult,
                        )
                        .controllerFocus(interaction, shape)
                        .testTag("endpoint-result-${result.peer}-${result.profile?.transport?.wireName}")
                        .padding(horizontal = 15.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            result.peer,
                            style = AetherTheme.type.Data,
                            color = if (selected) colors.brand else colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            stringResource((result.profile?.transport ?: settings.transport.probedAs).label),
                            style = AetherTheme.type.Small,
                            color = colors.text3,
                        )
                        Text(
                            when {
                                // Variation needs two samples; with one it read "0 ms",
                                // which looked like a perfectly steady endpoint.
                                result.successfulChecks > 1 -> stringResource(R.string.scan_stable,
                                    result.successfulChecks, result.attemptedChecks, result.jitterMillis)
                                result.successfulChecks > 0 -> stringResource(R.string.scan_checked,
                                    result.successfulChecks, result.attemptedChecks)
                                result.attemptedChecks > 0 -> stringResource(R.string.scan_handshake_only)
                                else -> stringResource(R.string.scan_pending_check)
                            },
                            style = AetherTheme.type.Small,
                            color = if (result.successfulChecks > 0) colors.brand else colors.text3,
                        )
                        result.profile?.let { profile ->
                            if (profile.fragmentTls || profile.encryptedHello) Text(
                                stringResource(R.string.scan_profile_details, profile.fragmentMode.wireName,
                                    stringResource(if (profile.fragmentTls) R.string.scan_on else R.string.scan_off),
                                    stringResource(if (profile.encryptedHello) R.string.scan_on else R.string.scan_off)),
                                style = AetherTheme.type.Small, color = colors.text3,
                            )
                        }
                    }
                    Text(stringResource(R.string.result_rttmillis_ms, result.rttMillis), style = AetherTheme.type.Data, color = colors.brand)
                }
            }
        }
        Note(
            stringResource(R.string.scan_help),
        )
        if (settings.transport in listOf(TunnelProtocol.MASQUE_IN_MASQUE, TunnelProtocol.WARP_IN_WARP, TunnelProtocol.WIREGUARD_OVER_MASQUE)) {
            Note(stringResource(R.string.scan_nested_note))
        }
    }
}

// ---------------------------------------------- advanced: network, stealth, safety ----

/** Settings > Advanced > Network and device: how the tunnel meets this phone and this network. */
@Composable
fun NetworkScreen(
    settings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit,
    onBack: (() -> Unit)? = null,
) {
    var portText by remember(settings.proxyPort) { mutableStateOf(settings.proxyPort.toString()) }
    // Keyed on the switch, not on the stored value. Saving is a round trip
    // through DataStore, so a field bound straight to settings is rewritten
    // with the old text between keystrokes and cannot be typed into.
    var upstreamText by remember(settings.upstreamProxy) { mutableStateOf(settings.upstreamProxy) }
    var dnsText by remember(settings.dnsServers) { mutableStateOf(settings.dnsServers) }
    var lanUserText by remember(settings.lanSharing) { mutableStateOf(settings.lanUsername) }
    var lanPassText by remember(settings.lanSharing) { mutableStateOf(settings.lanPassword) }
    val colors = AetherTheme.colors

    ScreenColumn {
        CrumbBar(stringResource(R.string.advanced), onBack = onBack)
        PageTitle(stringResource(R.string.advanced_network), stringResource(R.string.advanced_network_detail))
        AetherCard {
            CardHead(stringResource(R.string.addresses), stringResource(R.string.turn_off_ipv6_if_a_network_handles))
            Box(Modifier.padding(11.dp)) {
                Column {
                    SegGroup(
                        options = AddressFamily.entries,
                        selected = settings.addresses,
                        label = { stringResource(it.label) },
                        onSelect = { onSettingsChange(settings.copy(addresses = it)) },
                    )
                    EngineSettingsNotInUse(settings)
                    if (settings.addresses == AddressFamily.V6 && !networkHasGlobalIpv6()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.ipv6_only_no_ipv6_here),
                            style = AetherTheme.type.Small,
                            color = AetherTheme.colors.text2,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        AetherCard {
            Column(Modifier.padding(horizontal = 15.dp, vertical = 13.dp)) {
                val portInteraction = remember { MutableInteractionSource() }
                Text(stringResource(R.string.local_proxy_port), style = AetherTheme.type.RowTitle, color = colors.text)
                Text(
                    stringResource(R.string.where_proxy_only_mode_listens_on_this),
                    style = AetherTheme.type.Small,
                    color = colors.text2,
                )
                Spacer(Modifier.height(9.dp))
                OutlinedTextField(
                    value = portText,
                    onValueChange = { value ->
                        if (value.length <= 5 && value.all(Char::isDigit)) {
                            portText = value
                            value.toIntOrNull()
                                ?.takeIf { it in 1_024..65_535 }
                                ?.let { onSettingsChange(settings.copy(proxyPort = it)) }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .tvTextFieldSupport(portInteraction)
                        .testTag("proxy-port-field"),
                    interactionSource = portInteraction,
                    textStyle = AetherTheme.type.Data.copy(color = colors.text),
                    supportingText = { Text(stringResource(R.string.between_1024_and_65535), style = AetherTheme.type.Small) },
                    isError = portText.toIntOrNull() !in 1_024..65_535,
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = colors.ink1,
                        unfocusedContainerColor = colors.ink1,
                        errorContainerColor = colors.ink1,
                    ),
                )
            }

            Divider()
            ToggleSettingRow(
                title = stringResource(R.string.share_with_this_network),
                subtitle = stringResource(R.string.lets_other_devices_on_the_same_wi),
                checked = settings.lanSharing,
                onCheckedChange = { onSettingsChange(settings.copy(lanSharing = it)) },
                modifier = Modifier.testTag("lan-sharing-switch"),
            )

            if (settings.lanSharing) {
                Column(
                    Modifier.padding(start = 11.dp, end = 11.dp, bottom = 11.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    // The listener binds to every interface, so the address
                    // a client needs is the phone's own -- and nobody can
                    // guess it from a screen that only shows the port.
                    val address = remember(settings.lanSharing) {
                        LocalAddress.onLocalNetwork()
                    }
                    Text(
                        text = if (address != null) {
                            stringResource(R.string.point_devices_at, address, settings.proxyPort)
                        } else {
                            stringResource(R.string.join_a_wi_fi_network_to_get)
                        },
                        style = AetherTheme.type.Small,
                        color = colors.text2,
                        modifier = Modifier.testTag("lan-sharing-address"),
                    )

                    settings.lanSharingNotice()?.let { notice ->
                        Text(
                            text = stringResource(notice.text),
                            style = AetherTheme.type.Small,
                            color = when (notice.level) {
                                // Amber, not red: this one is a choice the
                                // user is allowed to keep, and the failure
                                // colour read as a field left unfilled.
                                LanNoticeLevel.CAUTION -> colors.signalWorking
                                LanNoticeLevel.PROBLEM -> colors.signalFailed
                            },
                            modifier = Modifier.testTag("lan-sharing-notice"),
                        )
                    }

                    Text(
                        text = stringResource(R.string.a_password_is_optional_leave_both_boxes),
                        style = AetherTheme.type.Small,
                        color = colors.text2,
                    )
                    LanCredentialField(
                        label = stringResource(R.string.username_optional),
                        value = lanUserText,
                        tag = "lan-username-field",
                        onValueChange = { entered ->
                            lanUserText = entered
                            onSettingsChange(settings.copy(lanUsername = entered))
                        },
                    )
                    LanCredentialField(
                        label = stringResource(R.string.password_optional),
                        value = lanPassText,
                        tag = "lan-password-field",
                        onValueChange = { entered ->
                            lanPassText = entered
                            onSettingsChange(settings.copy(lanPassword = entered))
                        },
                    )
                }
            }

            Divider()
            Column(Modifier.padding(horizontal = 15.dp, vertical = 13.dp)) {
                Text(stringResource(R.string.dns_inside_the_tunnel), style = AetherTheme.type.RowTitle, color = colors.text)
                Text(
                    stringResource(R.string.comma_separated_leave_empty_for_the_engine),
                    style = AetherTheme.type.Small,
                    color = colors.text2,
                )
                Spacer(Modifier.height(9.dp))
                PlainField(
                    value = dnsText,
                    tag = "dns-servers-field",
                    onValueChange = { entered ->
                        dnsText = entered
                        onSettingsChange(settings.copy(dnsServers = entered))
                    },
                )
            }

            Divider()
            Column(Modifier.padding(horizontal = 15.dp, vertical = 13.dp)) {
                Text(stringResource(R.string.dial_out_through_a_proxy), style = AetherTheme.type.RowTitle, color = colors.text)
                Text(
                    stringResource(R.string.send_everything_the_tunnel_dials_through_a),
                    style = AetherTheme.type.Small,
                    color = colors.text2,
                )
                Spacer(Modifier.height(9.dp))
                PlainField(
                    value = upstreamText,
                    tag = "upstream-proxy-field",
                    onValueChange = { entered ->
                        upstreamText = entered
                        onSettingsChange(settings.copy(upstreamProxy = entered))
                    },
                )
            }

        }
    }
}

/** Settings > Advanced > Traffic disguise: what makes the tunnel hard to recognise. */
@Composable
fun StealthScreen(
    settings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit,
    onBack: (() -> Unit)? = null,
) {
    val colors = AetherTheme.colors
    // Raw TLS fields are for someone matching a known-good client, so they stay
    // folded unless the global switch says to open everything.
    var expert by rememberSaveable { mutableStateOf(settings.showAdvanced) }
    // This page's state is saved across visits, so a switch flipped since the
    // last one has to be applied here rather than by the initial value.
    var previousAdvancedDefault by rememberSaveable { mutableStateOf(settings.showAdvanced) }
    LaunchedEffect(settings.showAdvanced) {
        if (previousAdvancedDefault != settings.showAdvanced) {
            expert = settings.showAdvanced
            previousAdvancedDefault = settings.showAdvanced
        }
    }

    ScreenColumn {
        CrumbBar(stringResource(R.string.advanced), onBack = onBack)
        PageTitle(stringResource(R.string.advanced_stealth), stringResource(R.string.advanced_stealth_detail))
        AetherCard {
            CardHead(stringResource(R.string.obfuscation), stringResource(R.string.makes_tunnel_traffic_harder_to_fingerprint_costs))
            EngineSettingsNotInUse(settings, Modifier.padding(horizontal = 11.dp))
            Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                NOIZE_PROFILES.forEach { (value, title, subtitle) ->
                    OptionRow(
                        code = null,
                        title = stringResource(title),
                        subtitle = stringResource(subtitle),
                        selected = settings.noizeProfile == value,
                        onClick = { onSettingsChange(settings.copy(noizeProfile = value)) },
                    )
                }
            }

        }
        Spacer(Modifier.height(12.dp))
        AetherCard {
            ToggleSettingRow(
                title = stringResource(R.string.split_the_tls_handshake),
                subtitle = stringResource(R.string.sends_the_first_packet_in_pieces_so),
                checked = settings.fragmentTls,
                onCheckedChange = { onSettingsChange(settings.copy(fragmentTls = it)) },
                modifier = Modifier.testTag("fragment-tls-switch"),
            )
            if (settings.fragmentTls) {
                Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    TlsFragmentMode.entries.forEach { mode ->
                        CheckRow(stringResource(mode.label), "", settings.tlsOptions.fragmentMode == mode) {
                            onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(fragmentMode = mode)))
                        }
                    }
                    if (settings.tlsOptions.fragmentMode == TlsFragmentMode.CUSTOM) {
                        var size by remember { mutableStateOf(settings.tlsOptions.fragmentSize) }
                        var delay by remember { mutableStateOf(settings.tlsOptions.fragmentDelay) }
                        Text(stringResource(R.string.tls_fragment_size), style = AetherTheme.type.Small, color = colors.text2)
                        PlainField(size, "fragment-size-field") {
                            size = it
                            onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(fragmentSize = it)))
                        }
                        Text(stringResource(R.string.tls_fragment_delay), style = AetherTheme.type.Small, color = colors.text2)
                        PlainField(delay, "fragment-delay-field") {
                            delay = it
                            onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(fragmentDelay = it)))
                        }
                        CheckRow(stringResource(R.string.tls_split_sni), "", settings.tlsOptions.splitSni) {
                            onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(splitSni = !settings.tlsOptions.splitSni)))
                        }
                    }
                    Note(stringResource(R.string.tls_fragment_scope))
                }
            }

            Divider()
            ToggleSettingRow(
                title = stringResource(R.string.encrypted_client_hello),
                subtitle = stringResource(R.string.hides_which_site_is_being_reached_only),
                checked = settings.encryptedHello,
                onCheckedChange = { onSettingsChange(settings.copy(encryptedHello = it)) },
                modifier = Modifier.testTag("ech-switch"),
            )
            if (settings.encryptedHello) {
                Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    CheckRow(stringResource(R.string.protocol_automatic), "", !settings.tlsOptions.customEch) {
                        onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(customEch = false)))
                    }
                    CheckRow(stringResource(R.string.tls_custom), "", settings.tlsOptions.customEch) {
                        onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(customEch = true)))
                    }
                    if (settings.tlsOptions.customEch) {
                        var ech by remember { mutableStateOf(settings.tlsOptions.echConfigList) }
                        Text(stringResource(R.string.tls_ech_config), style = AetherTheme.type.Small, color = colors.text2)
                        PlainField(ech, "ech-config-field") {
                            ech = it
                            onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(echConfigList = it)))
                        }
                    }
                    Text(stringResource(R.string.tls_ech_dns), style = AetherTheme.type.Small, color = colors.text2)
                    SettingsPlainField(settings.tlsOptions.echDns, "ech-dns-field") {
                        onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(echDns = it)))
                    }
                    Text(stringResource(R.string.tls_ech_domain), style = AetherTheme.type.Small, color = colors.text2)
                    SettingsPlainField(settings.tlsOptions.echDomain, "ech-domain-field") {
                        onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(echDomain = it)))
                    }
                    Note(stringResource(R.string.tls_ech_scope))
                }
            }

        }
        Spacer(Modifier.height(12.dp))
        AetherCard {
            AdvancedSection(
                badge = stringResource(R.string.tls_expert),
                expanded = expert,
                onToggle = { expert = !expert },
                tag = "tls-expert-toggle",
            ) {
                Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text(stringResource(R.string.tls_ciphers), style = AetherTheme.type.Small, color = colors.text2)
                    SettingsPlainField(settings.tlsOptions.tlsCiphers, "tls-ciphers-field") {
                        onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(tlsCiphers = it)))
                    }
                    Text(stringResource(R.string.tls_key_groups), style = AetherTheme.type.Small, color = colors.text2)
                    SettingsPlainField(settings.tlsGroups, "tls-groups-field") {
                        onSettingsChange(settings.copy(tlsGroups = it))
                    }
                    CheckRow(stringResource(R.string.tls_disable_grease), "", settings.tlsOptions.disableGrease) {
                        onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(disableGrease = !settings.tlsOptions.disableGrease)))
                    }
                    Text(stringResource(R.string.tls_enroll_address), style = AetherTheme.type.Small, color = colors.text2)
                    SettingsPlainField(settings.tlsOptions.enrollAddress, "enroll-address-field") {
                        onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(enrollAddress = it)))
                    }
                    Text(stringResource(R.string.tls13_ciphers), style = AetherTheme.type.Small, color = colors.text2)
                    SettingsPlainField(settings.tlsOptions.tls13Ciphers, "tls13-ciphers-field") {
                        onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(tls13Ciphers = it)))
                    }
                    Text(stringResource(R.string.tls_key_shares), style = AetherTheme.type.Small, color = colors.text2)
                    SettingsPlainField(settings.tlsOptions.tlsKeyShares, "tls-key-shares-field") {
                        onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(tlsKeyShares = it)))
                    }
                    Text(stringResource(R.string.masque_sni), style = AetherTheme.type.Small, color = colors.text2)
                    SettingsPlainField(settings.tlsOptions.masqueSni, "masque-sni-field") {
                        onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(masqueSni = it)))
                    }
                    Text(stringResource(R.string.masque_sni_pool), style = AetherTheme.type.Small, color = colors.text2)
                    SettingsPlainField(settings.tlsOptions.masqueSniPool, "masque-sni-pool-field", singleLine = false) {
                        onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(masqueSniPool = it)))
                    }
                    Note(stringResource(R.string.masque_sni_pool_help))
                    Text(stringResource(R.string.masque_opener), style = AetherTheme.type.Small, color = colors.text2)
                    MasqueOpener.entries.forEach { opener ->
                        CheckRow(stringResource(opener.label), "", settings.tlsOptions.masqueOpener == opener) {
                            onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(masqueOpener = opener)))
                        }
                    }
                    Text(stringResource(R.string.masque_nat64), style = AetherTheme.type.Small, color = colors.text2)
                    SettingsPlainField(settings.tlsOptions.masqueNat64, "masque-nat64-field") {
                        onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(masqueNat64 = it)))
                    }
                    Note(stringResource(R.string.masque_nat64_help))
                    Text(stringResource(R.string.masque_handshake_via), style = AetherTheme.type.Small, color = colors.text2)
                    SettingsPlainField(settings.tlsOptions.masqueHandshakeVia, "masque-handshake-via-field") {
                        onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(masqueHandshakeVia = it)))
                    }
                    Note(stringResource(R.string.masque_handshake_via_help))
                    CheckRow(stringResource(R.string.masque_wom_http3), "", settings.tlsOptions.masqueWomHttp3) {
                        onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(masqueWomHttp3 = !settings.tlsOptions.masqueWomHttp3)))
                    }
                    Text(stringResource(R.string.warp_api_host), style = AetherTheme.type.Small, color = colors.text2)
                    SettingsPlainField(settings.tlsOptions.apiHost, "warp-api-host-field") {
                        onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(apiHost = it)))
                    }
                    Text(stringResource(R.string.warp_api_sni), style = AetherTheme.type.Small, color = colors.text2)
                    SettingsPlainField(settings.tlsOptions.apiSni, "warp-api-sni-field") {
                        onSettingsChange(settings.copy(tlsOptions = settings.tlsOptions.copy(apiSni = it)))
                    }
                    Note(stringResource(R.string.tls_fingerprint_scope))
                }
            }
        }
        // Outside the folded section: it also covers the split and ECH fields above.
        settings.tlsOptions.validationError(settings.fragmentTls, settings.encryptedHello)?.let {
            Note(stringResource(it))
        }
        Spacer(Modifier.height(12.dp))
        AetherCard {
            Column(Modifier.padding(horizontal = 15.dp, vertical = 13.dp)) {
                Text(stringResource(R.string.wireguard_keepalive), style = AetherTheme.type.RowTitle, color = colors.text)
                Text(
                    stringResource(R.string.seconds_between_the_packets_that_hold_the),
                    style = AetherTheme.type.Small,
                    color = colors.text2,
                )
                Spacer(Modifier.height(9.dp))
                SegGroup(
                    options = listOf(5, 15, 25),
                    selected = settings.wgKeepalive,
                    label = { stringResource(R.string.it_s, it) },
                    onSelect = { onSettingsChange(settings.copy(wgKeepalive = it)) },
                )
            }

        }
    }
}

/** Settings > Advanced > Connection safety: what happens when a connection fails. */
@Composable
fun SafetyScreen(
    settings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit,
    onBack: (() -> Unit)? = null,
) {
    ScreenColumn {
        CrumbBar(stringResource(R.string.advanced), onBack = onBack)
        PageTitle(stringResource(R.string.advanced_safety), stringResource(R.string.advanced_safety_detail))
        AetherCard {
            ToggleSettingRow(
                title = stringResource(R.string.block_traffic_if_the_tunnel_fails),
                subtitle = stringResource(R.string.when_every_retry_is_spent_hold_a),
                checked = settings.killSwitch,
                onCheckedChange = { onSettingsChange(settings.copy(killSwitch = it)) },
                modifier = Modifier.testTag("kill-switch"),
            )

            if (settings.killSwitch) {
                Divider()
                ToggleSettingRow(
                    title = stringResource(R.string.keep_blocking_after_you_disconnect),
                    subtitle = stringResource(R.string.nothing_reaches_the_internet_between_sessions_un),
                    checked = settings.strictKillSwitch,
                    onCheckedChange = {
                        onSettingsChange(settings.copy(strictKillSwitch = it))
                    },
                    modifier = Modifier.testTag("strict-kill-switch"),
                )
            }

            Divider()
            ToggleSettingRow(
                title = stringResource(R.string.replace_a_refused_identity),
                subtitle = stringResource(R.string.if_cloudflare_stops_accepting_the_saved_identity),
                checked = settings.autoReprovision,
                onCheckedChange = { onSettingsChange(settings.copy(autoReprovision = it)) },
                modifier = Modifier.testTag("auto-reprovision-switch"),
            )

            Divider()
            ToggleSettingRow(
                title = stringResource(R.string.check_the_connection_works),
                subtitle = stringResource(R.string.sends_one_test_request_after_connecting_leave),
                checked = settings.validationEnabled,
                onCheckedChange = { onSettingsChange(settings.copy(validationEnabled = it)) },
                modifier = Modifier.testTag("validation-switch"),
            )

        }
    }
}

/** Shared with [RoutingRulesScreen]; it decides whether domain rules can match at all. */
@Composable
private fun RouteSniffRow(settings: AppSettings, onSettingsChange: (AppSettings) -> Unit) {
    ToggleSettingRow(
        title = stringResource(R.string.match_rules_on_domain_names),
        subtitle = stringResource(R.string.reads_the_name_from_a_connection_s),
        checked = settings.routeSniff,
        onCheckedChange = { onSettingsChange(settings.copy(routeSniff = it)) },
        modifier = Modifier.testTag("route-sniff-switch"),
    )
}

/** The three the engine's `from_profile` actually distinguishes. */
// The wire name the engine wants, then the two resource ids the row shows.
// Built once at class-load, so it holds ids rather than resolved text.
private val NOIZE_PROFILES = listOf(
    Triple("firewall", R.string.noize_firewall, R.string.default_padding_tuned_for_ordinary_filtering),
    Triple("gfw", R.string.noize_aggressive, R.string.heavier_padding_for_networks_that_inspect_closel),
    Triple("none", R.string.noize_off, R.string.no_obfuscation_faster_but_easier_to_block),
)

/**
 * One credential row for LAN sharing.
 *
 * Not password-masked. The user is reading this back to type it into another
 * machine, and a field of dots would have to be revealed to be useful -- the
 * threat here is somebody on the network, not somebody holding the phone.
 */
@Composable
private fun LanCredentialField(
    label: String,
    value: String,
    tag: String,
    onValueChange: (String) -> Unit,
) {
    val colors = AetherTheme.colors
    val interaction = remember { MutableInteractionSource() }
    OutlinedTextField(
        value = value,
        // Whitespace is dropped as it is typed rather than trimmed on save: a
        // trailing space in a password is invisible on screen and rejected by
        // the engine, which looks like the password itself being wrong.
        onValueChange = { entered -> onValueChange(entered.filterNot(Char::isWhitespace)) },
        modifier = Modifier
            .fillMaxWidth()
            .tvTextFieldSupport(interaction)
            .testTag(tag),
        interactionSource = interaction,
        textStyle = AetherTheme.type.Data.copy(color = colors.text),
        label = { Text(label, style = AetherTheme.type.Small) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = colors.ink1,
            unfocusedContainerColor = colors.ink1,
            errorContainerColor = colors.ink1,
        ),
    )
}

/** Keep typing synchronous while DataStore acknowledges earlier saves asynchronously. */
@Composable
private fun SettingsPlainField(
    value: String,
    tag: String,
    singleLine: Boolean = true,
    onValueChange: (String) -> Unit,
) {
    var text by rememberSaveable(tag) { mutableStateOf(value) }
    var editing by remember { mutableStateOf(false) }
    // An acknowledgement can contain a prefix of what is now being typed.
    // Accept external changes when idle without replacing an active edit.
    LaunchedEffect(value, editing) {
        if (!editing) text = value
    }
    PlainField(text, tag, Modifier.onFocusChanged { editing = it.isFocused }, singleLine = singleLine) { entered ->
        text = entered
        onValueChange(entered)
    }
}

/**
 * A single-line text field bound to a caller-held value.
 *
 * The caller keeps the text: settings are saved through DataStore, which is a
 * round trip, and a field bound straight to that is rewritten with the previous
 * value between keystrokes and cannot be typed into.
 */
@Composable
internal fun PlainField(
    value: String,
    tag: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    onValueChange: (String) -> Unit,
) {
    val colors = AetherTheme.colors
    val interaction = remember { MutableInteractionSource() }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .fillMaxWidth()
            .tvTextFieldSupport(interaction)
            .testTag(tag),
        interactionSource = interaction,
        textStyle = AetherTheme.type.Data.copy(color = colors.text),
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 3,
        maxLines = if (singleLine) 1 else 8,
        shape = RoundedCornerShape(14.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = colors.ink1,
            unfocusedContainerColor = colors.ink1,
            errorContainerColor = colors.ink1,
        ),
    )
}

/**
 * Which destinations bypass the tunnel, and which are refused outright.
 *
 * Two free-text lists rather than a row editor. The engine's grammar is richer
 * than a row of dropdowns would expose -- suffixes, keywords, regular
 * expressions, CIDR blocks and port ranges -- and a list is also something a
 * user can paste, share and keep, which a table of rows is not.
 */
@Composable
fun RoutingRulesScreen(
    settings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit,
    onBack: () -> Unit,
) {
    val colors = AetherTheme.colors
    var blockText by remember(settings.routeBlock) { mutableStateOf(settings.routeBlock) }
    var directText by remember(settings.routeDirect) { mutableStateOf(settings.routeDirect) }

    ScreenColumn {
        CrumbBar(stringResource(R.string.advanced), onBack = onBack)
        PageTitle(
            stringResource(R.string.routing_rules),
            stringResource(R.string.everything_not_named_here_goes_through_the),
        )

        AetherCard {
            CardHead(stringResource(R.string.routing_presets), stringResource(R.string.routing_presets_summary))
            RoutingPreset.entries.forEach { preset ->
                val (title, summary) = when (preset) {
                    RoutingPreset.IRANIAN_DOMAINS -> R.string.preset_iran to R.string.preset_iran_summary
                    RoutingPreset.LOCAL_NETWORK -> R.string.preset_local to R.string.preset_local_summary
                    RoutingPreset.COMMON_ADS -> R.string.preset_ads to R.string.preset_ads_summary
                }
                ToggleSettingRow(
                    title = stringResource(title), subtitle = stringResource(summary),
                    checked = preset in settings.routingPresets,
                    onCheckedChange = { enabled ->
                        onSettingsChange(settings.copy(
                            routingPresets = if (enabled) settings.routingPresets + preset else settings.routingPresets - preset,
                            routeSniff = if (enabled) true else settings.routeSniff,
                        ))
                    },
                    modifier = Modifier.testTag("routing-preset-${preset.name}"),
                )
            }
            Divider()
            RouteSniffRow(settings, onSettingsChange)
        }
        Spacer(Modifier.height(12.dp))
        ImportedRuleLists(settings, onSettingsChange)

        if (!settings.routeSniff) {
            AetherCard {
                CardHead(
                    stringResource(R.string.domain_rules_will_not_match),
                    stringResource(R.string.this_app_is_always_a_tun_front),
                )
                Spacer(Modifier.height(11.dp))
            }
            Spacer(Modifier.height(12.dp))
        }

        AetherCard {
            CardHead(
                stringResource(R.string.never_connect),
                stringResource(R.string.refused_before_anything_is_dialled_one_rule),
            )
            Box(Modifier.padding(11.dp)) {
                RuleField(
                    value = blockText,
                    tag = "route-block-field",
                    placeholder = stringResource(R.string.ads_example_com_nkeyword_tracker_nport_25),
                    onValueChange = { entered ->
                        blockText = entered
                        onSettingsChange(settings.copy(routeBlock = entered))
                    },
                )
            }
            NotUnderstood(blockText, "route-block-invalid")
        }

        Spacer(Modifier.height(12.dp))
        AetherCard {
            CardHead(
                stringResource(R.string.skip_the_tunnel),
                stringResource(R.string.reached_with_this_device_s_real_address),
            )
            Box(Modifier.padding(11.dp)) {
                RuleField(
                    value = directText,
                    tag = "route-direct-field",
                    placeholder = stringResource(R.string.bank_example_ir_nprivate_ncidr_10_0),
                    onValueChange = { entered ->
                        directText = entered
                        onSettingsChange(settings.copy(routeDirect = entered))
                    },
                )
            }
            NotUnderstood(directText, "route-direct-invalid")
        }

        Note(
            stringResource(R.string.a_plain_name_matches_it_and_everything),
        )

        if (settings.effectiveRouteDirect().isNotBlank()) {
            Text(
                stringResource(R.string.anything_under_skip_the_tunnel_leaves_with),
                style = AetherTheme.type.Small,
                color = colors.signalWorking,
                modifier = Modifier.padding(horizontal = 2.dp, vertical = 8.dp),
            )
        }
    }
}

/**
 * The lines of a rule list that will be ignored, said where they were typed.
 * They used to be dropped silently while the count still included them.
 */
@Composable
private fun NotUnderstood(text: String, tag: String) {
    val invalid = remember(text) { com.whitedns.whiteaesther.data.RouteRule.invalid(text) }
    if (invalid.isEmpty()) return
    Text(
        stringResource(R.string.rule_lines_not_understood, invalid.joinToString("  ·  ")),
        style = AetherTheme.type.Small,
        color = AetherTheme.colors.signalFailed,
        modifier = Modifier.padding(horizontal = 11.dp).padding(bottom = 11.dp).testTag(tag),
    )
}

/** A multi-line rule list. Monospaced, because these are patterns, not prose. */
@Composable
private fun RuleField(
    value: String,
    tag: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
) {
    val colors = AetherTheme.colors
    val interaction = remember { MutableInteractionSource() }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 108.dp)
            .tvTextFieldSupport(interaction)
            .testTag(tag),
        interactionSource = interaction,
        textStyle = AetherTheme.type.Data.copy(color = colors.text),
        placeholder = {
            Text(placeholder, style = AetherTheme.type.Data, color = colors.text3)
        },
        shape = RoundedCornerShape(14.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = colors.ink1,
            unfocusedContainerColor = colors.ink1,
            errorContainerColor = colors.ink1,
        ),
    )
}

// -------------------------------------------------------------- settings ----

/**
 * Which language the app speaks.
 *
 * Each option is written in its own language rather than translated into the
 * current one. Someone who has landed in a language they cannot read needs a
 * way back out, and "Persian" is no help to a reader who does not read English
 * -- but the word in Persian is.
 *
 * Changing this rebuilds the screen. Resources are resolved when an activity is
 * created, so nothing already drawn can change language in place.
 */
@Composable
private fun LanguageSetting(selected: AppLanguage, onSelect: (AppLanguage) -> Unit) {
    Column {
        CardHead(stringResource(R.string.language), stringResource(R.string.the_app_s_language_whatever_your_phone))
        Box(Modifier.padding(11.dp)) {
            SegGroup(
                options = AppLanguage.entries,
                selected = selected,
                label = { language ->
                    when (language) {
                        AppLanguage.SYSTEM -> "System"
                        AppLanguage.ENGLISH -> "English"
                        AppLanguage.PERSIAN -> "فارسی"
                    }
                },
                onSelect = onSelect,
            )
        }
    }
}

@Composable
fun SettingsScreen(
    settings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit,
    batteryExempt: Boolean,
    onRequestBatteryExemption: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onAddTile: () -> Unit,
    onAddWidget: () -> Unit,
    onGoToAdvanced: () -> Unit,
    onGoToDiagnostics: () -> Unit,
    onGoToAbout: () -> Unit,
    isTelevision: Boolean = false,
    advancedModifier: Modifier = Modifier,
    diagnosticsModifier: Modifier = Modifier,
    aboutModifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    ScreenColumn {
        if (onBack != null) CrumbBar(stringResource(R.string.settings), onBack = onBack)
        PageTitle(stringResource(R.string.settings))

        AetherCard {
            CardHead(stringResource(R.string.appearance), stringResource(R.string.system_follows_your_phone_s_light_or))
            Box(Modifier.padding(11.dp)) {
                SegGroup(
                    options = ThemeMode.entries,
                    selected = settings.themeMode,
                    label = { stringResource(it.label) },
                    onSelect = { onSettingsChange(settings.copy(themeMode = it)) },
                )
            }
            Divider()
            LanguageSetting(
                selected = settings.language,
                onSelect = { onSettingsChange(settings.copy(language = it)) },
            )
            // "Show advanced controls" was here. Since Advanced became its own
            // pages it opened one folded TLS section and nothing else, and that
            // section has its own toggle.
        }

        // Only where the platform can ask. Before Android 13 the tile is still
        // there, but the user has to find it in the shade's own edit screen.
        if (!isTelevision && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            Spacer(Modifier.height(12.dp))
            AetherCard {
                SettingRow(
                    title = stringResource(R.string.add_a_quick_settings_tile),
                    subtitle = stringResource(R.string.connect_and_disconnect_from_the_notification_sha),
                ) {
                    OutlineButton(
                        text = stringResource(R.string.add),
                        modifier = Modifier.testTag("add-tile-button"),
                        onClick = onAddTile,
                    )
                }
            }
        }

        // The same offer for people who do not use the shade. Asking to pin is
        // only possible where the launcher supports it, which is why the button
        // is drawn either way and the answer is a message rather than a missing
        // control -- a launcher that cannot pin still shows the widget in its
        // own picker.
        if (!isTelevision) {
            Spacer(Modifier.height(12.dp))
            AetherCard {
                SettingRow(
                    title = stringResource(R.string.add_a_home_screen_widget),
                    subtitle = stringResource(R.string.connect_and_disconnect_from_the_home_screen),
                ) {
                    OutlineButton(
                        text = stringResource(R.string.add),
                        modifier = Modifier.testTag("add-widget-button"),
                        onClick = onAddWidget,
                    )
                }
            }
        }

        // Doze and OEM battery managers drop the tunnel with the screen off.
        // Only offered when it is actually needed, and dropped for good once
        // the user says they have dealt with it -- on a phone that ignores the
        // request there is no platform answer left to wait for.
        if (!batteryExempt && !settings.batteryNoticeDismissed) {
            Spacer(Modifier.height(12.dp))
            AetherCard {
                if (settings.batteryRequestIgnored) {
                    // The dialog was opened and changed nothing, so repeating
                    // it is the one thing already known not to work here.
                    CardHead(
                        stringResource(R.string.set_this_in_your_phone_s_settings),
                        stringResource(R.string.this_phone_keeps_its_own_battery_rules),
                    )
                    Column(
                        Modifier.padding(11.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PrimaryButton(
                            text = stringResource(R.string.open_app_settings),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("battery-app-settings-button"),
                            onClick = onOpenAppSettings,
                        )
                        OutlineButton(
                            text = stringResource(R.string.i_ve_done_this),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("battery-dismiss-button"),
                            onClick = {
                                onSettingsChange(settings.copy(batteryNoticeDismissed = true))
                            },
                        )
                    }
                } else {
                    CardHead(
                        stringResource(R.string.keep_running_in_the_background),
                        stringResource(R.string.android_is_allowed_to_suspend_whiteaesther_while),
                    )
                    Box(Modifier.padding(11.dp)) {
                        PrimaryButton(
                            text = stringResource(R.string.allow_background_running),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("battery-exemption-button"),
                            onClick = onRequestBatteryExemption,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        AetherCard {
            RowCard(
                icon = AetherIcons.Pulse,
                title = stringResource(R.string.settings_help),
                subtitle = stringResource(R.string.see_what_happened_and_send_a_report),
                modifier = diagnosticsModifier.testTag("settings-diagnostics"),
                onClick = onGoToDiagnostics,
            )
            Divider()
            RowCard(
                icon = AetherIcons.Info,
                title = stringResource(R.string.about_whiteaesther),
                subtitle = stringResource(R.string.version_engine_build_and_licences),
                modifier = aboutModifier.testTag("settings-about"),
                onClick = onGoToAbout,
            )
        }

        Spacer(Modifier.height(12.dp))
        AetherCard {
            RowCard(
                icon = AetherIcons.Sliders,
                title = stringResource(R.string.advanced),
                subtitle = stringResource(R.string.settings_advanced_summary),
                modifier = advancedModifier.testTag("settings-advanced"),
                onClick = onGoToAdvanced,
            )
        }

        Spacer(Modifier.height(20.dp))
        CommunityFooter()
    }
}

/**
 * Closes the settings list rather than sitting in it as one more row: this is
 * where to go for help or news, not a preference to change.
 */
@Composable
private fun CommunityFooter() {
    val colors = AetherTheme.colors
    val uriHandler = LocalUriHandler.current
    val interaction = remember { MutableInteractionSource() }
    var unavailable by rememberSaveable { mutableStateOf(false) }
    val openCommunity = {
        unavailable = runCatching { uriHandler.openUri("https://t.me/whitedns") }.isFailure
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(colors.cyan.copy(alpha = 0.10f))
                .border(1.dp, colors.cyan.copy(alpha = 0.34f), CircleShape)
                .tvControllerActivation(onClick = openCommunity)
                .clickable(interaction, LocalIndication.current, role = Role.Button, onClick = openCommunity)
                .controllerFocus(interaction, CircleShape)
                .testTag("telegram-link")
                .padding(start = 16.dp, end = 20.dp, top = 11.dp, bottom = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(AetherIcons.Telegram, null, Modifier.size(19.dp), colors.cyan)
            Text(stringResource(R.string.join_us_on_telegram), style = AetherTheme.type.RowTitle, color = colors.cyan)
        }
        if (unavailable) {
            Text(
                stringResource(R.string.no_app_on_this_device_can_open),
                style = AetherTheme.type.Small,
                color = colors.signalFailed,
                modifier = Modifier.padding(top = 8.dp).testTag("telegram-unavailable"),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            stringResource(R.string.t_me_whitedns),
            style = AetherTheme.type.Data.copy(fontSize = 12.5f.sp),
            color = colors.text3,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.news_releases_and_help),
            style = AetherTheme.type.Small,
            color = colors.text3,
        )
        Spacer(Modifier.height(18.dp))
        Icon(AetherIcons.Globe, null, Modifier.size(22.dp), colors.text3.copy(alpha = 0.5f))
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.whiteaesther_com_whitedns_whiteaesther_buildconf, com.whitedns.whiteaesther.BuildConfig.VERSION_NAME),
            style = AetherTheme.type.Small.copy(fontSize = 12.sp),
            color = colors.text3,
        )
    }
}

@Composable
fun IdentityScreen(
    settings: AppSettings,
    message: IdentityMessage? = null,
    onExport: () -> Unit = {},
    onImport: () -> Unit = {},
    onBack: () -> Unit,
) {
    val colors = AetherTheme.colors
    ScreenColumn {
        CrumbBar(stringResource(R.string.advanced), onBack = onBack)
        PageTitle(
            stringResource(R.string.identity_access),
            stringResource(R.string.whiteaesther_issues_this_device_its_own_identity),
        )
        AetherCard {
            FactRow(stringResource(R.string.fact_identity), stringResource(R.string.generated_on_first_connect))
            Divider()
            FactRow(stringResource(R.string.private_key), stringResource(R.string.app_private_storage))
            Divider()
            FactRow(stringResource(R.string.leaves_this_device), stringResource(R.string.only_if_you_save_a_backup))
            Divider()
            FactRow(stringResource(R.string.organisation_team), stringResource(R.string.not_configured))
        }

        Spacer(Modifier.height(12.dp))
        AetherCard {
            CardHead(
                stringResource(R.string.back_up_your_identity),
                stringResource(R.string.uninstalling_deletes_it_and_a_new_one),
            )
            Divider()
            RowCard(
                icon = AetherIcons.Send,
                title = stringResource(R.string.save_a_backup),
                subtitle = stringResource(R.string.write_this_device_s_identity_to_a),
                iconTint = colors.cyan,
                trailing = false,
                onClick = onExport,
            )
            Divider()
            RowCard(
                icon = AetherIcons.Key,
                title = stringResource(R.string.restore_from_a_backup),
                subtitle = stringResource(R.string.use_an_identity_saved_from_this_or),
                iconTint = colors.brand,
                trailing = false,
                onClick = onImport,
            )
        }

        if (message != null) {
            Spacer(Modifier.height(12.dp))
            AttentionCard(
                tone = if (message.isError) colors.signalFailed else colors.brand,
                title = if (message.isError) stringResource(R.string.that_did_not_work) else stringResource(R.string.done),
                body = message.text,
            )
        }

        Note(
            stringResource(R.string.cloudflare_limits_how_many_identities_one_networ),
        )
        Note(
            stringResource(R.string.treat_the_file_like_a_password_anyone),
        )
    }
}

@Composable
fun AboutScreen(nativeVersion: String?, settings: AppSettings, onBack: () -> Unit) {
    ScreenColumn {
        CrumbBar(stringResource(R.string.settings_about), onBack = onBack)
        PageTitle(stringResource(R.string.about_whiteaesther))
        AetherCard {
            FactRow(
                stringResource(R.string.app_version),
                "${com.whitedns.whiteaesther.BuildConfig.VERSION_NAME} (${com.whitedns.whiteaesther.BuildConfig.VERSION_CODE})",
                mono = true,
            )
            Divider()
            FactRow(stringResource(R.string.fact_engine), nativeVersion ?: stringResource(R.string.fact_unavailable), mono = true)
            Divider()
            FactRow(stringResource(R.string.fact_package), com.whitedns.whiteaesther.BuildConfig.APPLICATION_ID, mono = true)
        }
        Spacer(Modifier.height(12.dp))
        AetherCard {
            CardHead(stringResource(R.string.privacy_by_default))
            Spacer(Modifier.height(6.dp))
            FactRow(stringResource(R.string.proxy_bind), settings.proxyBindLabel(), mono = true)
            Divider()
            FactRow(stringResource(R.string.fact_backups), stringResource(R.string.fact_disabled))
            Divider()
            FactRow(stringResource(R.string.cleartext_traffic), stringResource(R.string.fact_blocked))
        }
        Spacer(Modifier.height(12.dp))
        AetherCard {
            CardHead(stringResource(R.string.licence_and_source))
            Spacer(Modifier.height(6.dp))
            FactRow(stringResource(R.string.fact_licence), "AGPL-3.0")
            Divider()
            FactRow(stringResource(R.string.fact_source), "github.com/WhiteDNS/WhiteAestherMobile", mono = true)
        }
        Note(
            stringResource(R.string.whiteaesthermobile_and_the_aether_engine_it_embe),
        )
    }
}

// ----------------------------------------------------------- diagnostics ----

enum class LogDetail(@StringRes val label: Int) {
    BASIC(R.string.detail_basic),
    VERBOSE(R.string.detail_verbose),
}

@Composable
fun DiagnosticsScreen(
    settings: AppSettings,
    status: EngineStatus,
    nativeVersion: String?,
    entries: List<LogEntry>,
    onBack: (() -> Unit)?,
    onShare: (String) -> Unit,
    onCopy: (String) -> Unit,
    onClear: () -> Unit,
    diagState: NetworkDiagUiState = NetworkDiagUiState(),
    onSetDiagRegion: (DiagRegion) -> Unit = {},
    onSetDiagQuickOnly: (Boolean) -> Unit = {},
    onRunNetworkDiag: (Boolean) -> Unit = {},
    onCancelNetworkDiag: () -> Unit = {},
    onApplyDiagRecommendations: () -> Unit = {},
    onShareHtmlReport: (String) -> Unit = {},
) {
    val colors = AetherTheme.colors
    var detail by rememberSaveable { mutableStateOf(LogDetail.BASIC) }
    var includeDevice by rememberSaveable { mutableStateOf(true) }
    var includeEvents by rememberSaveable { mutableStateOf(true) }
    var includeSettings by rememberSaveable { mutableStateOf(false) }
    var includeNetworkDiag by rememberSaveable { mutableStateOf(true) }
    var redact by rememberSaveable { mutableStateOf(true) }
    val isPersian = LocalLayoutDirection.current == LayoutDirection.Rtl
    val connected = status.stage !in setOf(EngineStage.IDLE, EngineStage.ERROR)

    val shown = remember(entries, detail) {
        if (detail == LogDetail.VERBOSE) entries else entries.filter { it.level != LogLevel.DEBUG }
    }
    val report = remember(
        shown, includeDevice, includeEvents, includeSettings, includeNetworkDiag, redact,
        nativeVersion, diagState.summary, isPersian,
    ) {
        buildReport(
            settings = settings,
            nativeVersion = nativeVersion,
            entries = shown,
            includeDevice = includeDevice,
            includeEvents = includeEvents,
            includeSettings = includeSettings,
            redact = redact,
            networkDiag = if (includeNetworkDiag) diagState.summary else null,
            isPersian = isPersian,
        )
    }

    ScreenColumn {
        if (onBack != null) CrumbBar(stringResource(R.string.home_logs_title), onBack = onBack)
        PageTitle(stringResource(R.string.home_logs_title), stringResource(R.string.if_something_is_broken_send_this_to))

        if (diagState.available) {
            NetworkDiagnosisCard(
                diagState = diagState,
                connected = connected,
                isPersian = isPersian,
                redact = redact,
                onSetRegion = onSetDiagRegion,
                onSetQuickOnly = onSetDiagQuickOnly,
                onRun = { onRunNetworkDiag(redact) },
                onCancel = onCancelNetworkDiag,
                onApplyRecommendations = onApplyDiagRecommendations,
                onExportHtml = { path -> onShareHtmlReport(path) },
            )
            Spacer(Modifier.height(12.dp))
        }

        AetherCard {
            CardHead(stringResource(R.string.detail_level), stringResource(R.string.turn_verbose_on_reproduce_the_problem_then))
            Box(Modifier.padding(11.dp)) {
                SegGroup(
                    options = LogDetail.entries,
                    selected = detail,
                    label = { stringResource(it.label) },
                    onSelect = { detail = it },
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        AetherCard {
            Column(Modifier.padding(horizontal = 15.dp, vertical = 13.dp)) {
                SectionLabel(stringResource(R.string.activity))
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.shown_size_events, shown.size), style = AetherTheme.type.Data, color = colors.text2)
            }
            if (shown.isEmpty()) {
                Divider()
                Text(
                    stringResource(R.string.nothing_recorded_yet_connect_once_and_the),
                    style = AetherTheme.type.Small,
                    color = colors.text3,
                    modifier = Modifier.padding(horizontal = 15.dp, vertical = 13.dp),
                )
            }
            Column(
                Modifier
                    .heightIn(max = 260.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                shown.takeLast(60).forEach { entry ->
                    Divider()
                    // One stop per event for TalkBack: time, level, tag and
                    // message together, instead of four swipes per line.
                    Column(
                        Modifier
                            .semantics(mergeDescendants = true) {}
                            .padding(horizontal = 15.dp, vertical = 8.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            Text(entry.formattedTime(), style = AetherTheme.type.LogLine, color = colors.text3)
                            Text(
                                entry.level.name,
                                style = AetherTheme.type.LogLine.copy(fontWeight = FontWeight.Medium),
                                color = when (entry.level) {
                                    LogLevel.ERROR -> colors.signalFailed
                                    LogLevel.WARN -> colors.signalWorking
                                    LogLevel.INFO -> colors.brand
                                    LogLevel.DEBUG -> colors.text3
                                },
                            )
                            Text(entry.tag, style = AetherTheme.type.LogLine, color = colors.cyan)
                        }
                        Text(entry.message, style = AetherTheme.type.LogLine, color = colors.text2)
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        AetherCard {
            CardHead(stringResource(R.string.send_to_the_developer), stringResource(R.string.nothing_leaves_your_phone_until_you_tap))
            Spacer(Modifier.height(6.dp))
            CheckRow(stringResource(R.string.app_and_engine_version), stringResource(R.string.always_included_a_report_without_it_cannot), true, null)
            Divider()
            CheckRow(stringResource(R.string.phone_model_and_android_version), deviceLine(), includeDevice) { includeDevice = it }
            Divider()
            CheckRow(stringResource(R.string.connection_log), stringResource(R.string.the_events_listed_above), includeEvents) { includeEvents = it }
            Divider()
            CheckRow(stringResource(R.string.your_settings), stringResource(R.string.profile_transport_coverage_and_port), includeSettings) { includeSettings = it }
            if (diagState.summary != null) {
                Divider()
                CheckRow(
                    stringResource(R.string.net_diag_include_in_report),
                    stringResource(R.string.net_diag_include_subtitle),
                    includeNetworkDiag,
                ) { includeNetworkDiag = it }
            }
            Divider()
            ToggleSettingRow(
                title = stringResource(R.string.hide_ip_addresses),
                subtitle = stringResource(R.string.replaces_them_with_placeholders_most_problems_ca),
                checked = redact,
                onCheckedChange = { redact = it },
                modifier = Modifier.testTag("redact-switch"),
            )
            Divider()
            Column(Modifier.padding(horizontal = 15.dp, vertical = 13.dp)) {
                SectionLabel(stringResource(R.string.exactly_what_will_be_sent))
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.ink1)
                        .border(1.dp, colors.line, RoundedCornerShape(14.dp))
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp),
                ) {
                    Text(report, style = AetherTheme.type.LogLine, color = colors.text2)
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            OutlineButton(
                text = stringResource(R.string.copy),
                icon = AetherIcons.Copy,
                modifier = Modifier.weight(1f),
                onClick = { onCopy(report) },
            )
            PrimaryButton(
                text = stringResource(R.string.send),
                icon = AetherIcons.Send,
                modifier = Modifier
                    .weight(1f)
                    .testTag("send-report-button"),
                onClick = { onShare(report) },
            )
        }

        Spacer(Modifier.height(12.dp))
        OutlineButton(text = stringResource(R.string.clear_log), modifier = Modifier.fillMaxWidth(), onClick = onClear)
        Note(stringResource(R.string.reports_are_only_used_to_fix_problems))
    }
}

@Composable
private fun NetworkDiagnosisCard(
    diagState: NetworkDiagUiState,
    connected: Boolean,
    isPersian: Boolean,
    redact: Boolean,
    onSetRegion: (DiagRegion) -> Unit,
    onSetQuickOnly: (Boolean) -> Unit,
    onRun: () -> Unit,
    onCancel: () -> Unit,
    onApplyRecommendations: () -> Unit,
    onExportHtml: (String) -> Unit,
) {
    val colors = AetherTheme.colors
    AetherCard {
        CardHead(
            stringResource(R.string.net_diag_title),
            stringResource(R.string.net_diag_subtitle),
        )
        Column(
            Modifier.padding(horizontal = 15.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SegGroup(
                options = DiagRegion.entries,
                selected = diagState.region,
                label = {
                    stringResource(
                        if (it == DiagRegion.IR) R.string.net_diag_region_ir else R.string.net_diag_region_global,
                    )
                },
                onSelect = onSetRegion,
            )
            SegGroup(
                options = listOf(true, false),
                selected = diagState.quickOnly,
                label = {
                    stringResource(
                        if (it) R.string.net_diag_mode_quick else R.string.net_diag_mode_full,
                    )
                },
                onSelect = onSetQuickOnly,
            )
            if (connected) {
                Text(
                    stringResource(R.string.net_diag_disconnect_first),
                    style = AetherTheme.type.Small,
                    color = colors.signalWorking,
                )
            }
            if (diagState.running) {
                val fraction = (diagState.percent.coerceIn(0, 100) / 100f)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(colors.ink1),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(fraction)
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(colors.brand),
                        )
                    }
                    Text(
                        buildString {
                            append("${diagState.percent}%")
                            if (diagState.detail.isNotBlank()) append(" · ${diagState.detail}")
                        },
                        style = AetherTheme.type.LogLine,
                        color = colors.text2,
                    )
                }
                OutlineButton(
                    text = stringResource(
                        if (diagState.cancelling) R.string.net_diag_cancelling else R.string.net_diag_cancel,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !diagState.cancelling,
                    onClick = onCancel,
                )
            } else {
                PrimaryButton(
                    text = stringResource(R.string.net_diag_run),
                    icon = AetherIcons.Pulse,
                    modifier = Modifier.fillMaxWidth().testTag("run-network-diag-button"),
                    enabled = !connected,
                    onClick = onRun,
                )
            }
            diagState.error?.let { err ->
                Text(err, style = AetherTheme.type.Small, color = colors.signalFailed)
            }
            diagState.appliedMessage?.let { msg ->
                Text(msg, style = AetherTheme.type.Small, color = colors.brand)
            }
            diagState.summary?.let { summary ->
                Divider()
                val scoreColor = when {
                    summary.healthScore >= 70 -> colors.brand
                    summary.healthScore >= 40 -> colors.signalWorking
                    else -> colors.signalFailed
                }
                val headline = if (isPersian) {
                    summary.headlineFa.ifBlank { summary.headlineEn }
                } else {
                    summary.headlineEn.ifBlank { summary.headlineFa }
                }
                Text(
                    stringResource(R.string.net_diag_score, summary.healthScore, summary.censorshipSeverity),
                    style = AetherTheme.type.Data,
                    color = scoreColor,
                )
                if (headline.isNotBlank()) {
                    Text(headline, style = AetherTheme.type.Small, color = colors.text)
                }
                val flags = buildList {
                    if (summary.dnsSpoofed) add(stringResource(R.string.net_diag_flag_dns_spoof) to false)
                    if (summary.quicBlocked) add(stringResource(R.string.net_diag_flag_quic_blocked) to false)
                    if (summary.antiFragTrapDetected) add(stringResource(R.string.net_diag_flag_antifrag) to false)
                    else if (summary.sniResetConfirmed) add(stringResource(R.string.net_diag_flag_sni_rst) to false)
                    if (summary.bareIpDohWorks) add(stringResource(R.string.net_diag_flag_doh_ok) to true)
                }
                if (flags.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        flags.chunked(2).forEach { pair ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                pair.forEach { (label, ok) ->
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(colors.ink1)
                                            .border(1.dp, if (ok) colors.brand else colors.line, RoundedCornerShape(8.dp))
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            label,
                                            style = AetherTheme.type.LogLine,
                                            color = if (ok) colors.brand else colors.signalWorking,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (summary.domesticMbps > 0 || summary.internationalMbps > 0) {
                    Text(
                        stringResource(
                            R.string.net_diag_speed_domestic,
                            "%.2f".format(summary.domesticMbps),
                            "%.1f".format(summary.domesticPingMs),
                        ),
                        style = AetherTheme.type.LogLine,
                        color = colors.text2,
                    )
                    Text(
                        stringResource(
                            R.string.net_diag_speed_international,
                            "%.2f".format(summary.internationalMbps),
                            "%.1f".format(summary.foreignPingMs),
                        ),
                        style = AetherTheme.type.LogLine,
                        color = colors.text2,
                    )
                }
                val findings = if (isPersian) {
                    summary.findingsFa.ifEmpty { summary.findingsEn }
                } else {
                    summary.findingsEn.ifEmpty { summary.findingsFa }
                }
                findings.take(4).forEach { finding ->
                    Text("• $finding", style = AetherTheme.type.Small, color = colors.text2)
                }
                val canApply = summary.suggestsHeaderSplit() || summary.suggestsRecordSplit() ||
                    summary.suggestedEchDns() != null
                if (canApply) {
                    OutlineButton(
                        text = stringResource(R.string.net_diag_apply_recommended),
                        modifier = Modifier.fillMaxWidth().testTag("apply-network-diag-button"),
                        onClick = onApplyRecommendations,
                    )
                }
                diagState.htmlPath?.let { path ->
                    OutlineButton(
                        text = stringResource(R.string.net_diag_export_html),
                        icon = AetherIcons.Send,
                        modifier = Modifier.fillMaxWidth().testTag("export-html-diag-button"),
                        onClick = { onExportHtml(path) },
                    )
                }
            }
            if (redact) {
                Text(
                    stringResource(R.string.hide_ip_addresses),
                    style = AetherTheme.type.LogLine,
                    color = colors.text3,
                )
            }
        }
    }
}

@Composable
private fun CheckRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
) {
    val colors = AetherTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .then(
                if (onCheckedChange != null) {
                    Modifier
                        .tvControllerActivation { onCheckedChange(!checked) }
                        .toggleable(
                            value = checked,
                            interactionSource = interaction,
                            indication = LocalIndication.current,
                            role = Role.Checkbox,
                            onValueChange = onCheckedChange,
                        )
                        .controllerFocus(interaction, shape)
                } else {
                    Modifier.semantics(mergeDescendants = true) {}
                },
            )
            .padding(horizontal = 15.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(20.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (checked) colors.brand else Color.Transparent)
                .border(
                    1.8.dp,
                    if (checked) colors.brand else colors.line,
                    RoundedCornerShape(6.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) Icon(AetherIcons.Check, null, Modifier.size(12.dp), colors.onBrand)
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = AetherTheme.type.RowTitle,
                color = if (onCheckedChange == null) colors.text2 else colors.text,
            )
            Text(subtitle, style = AetherTheme.type.Small, color = colors.text2)
        }
    }
}

private fun deviceLine(): String = "${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}"

private val IPV4 = Regex("""\b\d{1,3}(\.\d{1,3}){3}\b(:\d+)?""")
private val IPV6 = Regex("""\[[0-9a-fA-F:]+](:\d+)?""")

private fun redactAddresses(line: String): String =
    IPV6.replace(IPV4.replace(line, "0.0.0.0:port"), "[ipv6]:port")

internal fun buildReport(
    settings: AppSettings,
    nativeVersion: String?,
    entries: List<LogEntry>,
    includeDevice: Boolean,
    includeEvents: Boolean,
    includeSettings: Boolean,
    redact: Boolean,
    networkDiag: NetworkDiagSummary? = null,
    isPersian: Boolean = false,
): String = buildString {
    appendLine("app ${com.whitedns.whiteaesther.BuildConfig.VERSION_NAME} (${com.whitedns.whiteaesther.BuildConfig.VERSION_CODE})")
    appendLine("engine ${nativeVersion ?: "unavailable"}")
    if (includeDevice) appendLine("device ${deviceLine()}")
    if (includeSettings) {
        appendLine(
            "settings profile=${settings.activeProfile().name.lowercase()} transport=${settings.transport.wireName} " +
                "scan=${settings.scanStrategy.wireName} coverage=${settings.mode.wireName} " +
                "noize=${settings.noizeProfile} bind=${settings.proxyBindLabel()} lanAuth=${settings.lanCredentialsUsable()} addresses=${settings.addresses.wireName}",
        )
    }
    if (networkDiag != null) {
        appendLine()
        val block = networkDiag.formatForReport(isPersian)
        appendLine(if (redact) redactAddresses(block) else block)
    }
    if (includeEvents) {
        appendLine()
        entries.takeLast(120).forEach { entry ->
            val line = "${entry.formattedTime()} ${entry.level} ${entry.tag} ${entry.message}"
            appendLine(if (redact) redactAddresses(line) else line)
        }
    }
    if (redact) {
        appendLine()
        append("# IP addresses replaced")
    }
}

/**
 * Whether the network under the tunnel has a global IPv6 address. Read from
 * the system, not guessed: a VPN interface is skipped, since this app's own
 * would always say yes.
 */
@Composable
private fun networkHasGlobalIpv6(): Boolean {
    val context = androidx.compose.ui.platform.LocalContext.current
    return androidx.compose.runtime.remember(context) {
        val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java)
        connectivity?.allNetworks.orEmpty().any { network ->
            val capabilities = connectivity?.getNetworkCapabilities(network)
            capabilities != null &&
                capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                !capabilities.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) &&
                connectivity.getLinkProperties(network)?.linkAddresses.orEmpty().any { link ->
                    val address = link.address
                    address is java.net.Inet6Address && !address.isLinkLocalAddress &&
                        !address.isSiteLocalAddress && !address.isLoopbackAddress &&
                        (address.address[0].toInt() and 0xFE) != 0xFC
                }
        }
    }
}

/**
 * Said, not hidden: a setting that does nothing for this connection is still
 * the one that will apply when Aether is back in the path, so it stays
 * editable, with the reason next to it.
 */
@Composable
private fun EngineSettingsNotInUse(settings: AppSettings, modifier: Modifier = Modifier) {
    if (settings.engineSettingsApply) return
    Note(
        stringResource(R.string.engine_settings_not_in_use, stringResource(settings.carrier.label)),
        modifier,
    )
}
