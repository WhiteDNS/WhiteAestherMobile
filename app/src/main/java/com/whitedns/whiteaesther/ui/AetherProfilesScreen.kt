package com.whitedns.whiteaesther.ui

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.whitedns.whiteaesther.R
import com.whitedns.whiteaesther.data.AetherProfile
import com.whitedns.whiteaesther.data.AetherProfileChange
import com.whitedns.whiteaesther.data.AetherProfileEntry
import com.whitedns.whiteaesther.data.AetherProfileImport
import com.whitedns.whiteaesther.data.AetherProfileLibrary
import com.whitedns.whiteaesther.data.AppSettings
import com.whitedns.whiteaesther.data.EndpointAddress
import com.whitedns.whiteaesther.data.TunnelProtocol
import com.whitedns.whiteaesther.ui.theme.AetherTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AetherProfilesScreen(
    settings: AppSettings,
    library: AetherProfileLibrary,
    regions: List<String>,
    onImport: suspend (String?) -> AetherProfileImport,
    onSelect: (AetherProfile?) -> Unit,
    onChange: suspend (AetherProfileChange) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf("") }
    var showCountries by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<AetherProfileEntry?>(null) }
    var deleting by remember { mutableStateOf<AetherProfileEntry?>(null) }
    var changing by remember { mutableStateOf(false) }
    val active = settings.aetherProfile
    val shared = active ?: AetherProfile.fromSettings(settings)
    val importLabel = when {
        importing -> R.string.aether_import_wait
        library.hasSubscription && input.trimStart().startsWith("https://", ignoreCase = true) ->
            R.string.aether_subscription_replace
        else -> R.string.aether_import
    }

    fun importProfiles(source: String?) {
        if (importing) return
        importing = true
        scope.launch {
            try {
                val result = onImport(source)
                input = ""
                report = resources.getString(R.string.aether_import_result, result.profiles.size, result.skipped)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                report = resources.getString(R.string.aether_import_failed)
            } finally {
                importing = false
            }
        }
    }

    fun changeProfile(change: AetherProfileChange, onDone: () -> Unit = {}) {
        if (changing) return
        changing = true
        scope.launch {
            try {
                onChange(change)
                onDone()
                report = ""
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                report = resources.getString(R.string.aether_profile_change_failed)
            } finally {
                changing = false
            }
        }
    }

    editing?.let { entry ->
        AetherProfileEditor(entry, changing, onDismiss = { editing = null }) { updated ->
            changeProfile(AetherProfileChange.Save(entry.profile.takeUnless { entry.subscribed }, updated)) {
                editing = null
            }
        }
    }
    deleting?.let { entry ->
        AlertDialog(
            onDismissRequest = { if (!changing) deleting = null },
            title = { Text(stringResource(R.string.aether_profile_delete)) },
            text = { Text(entry.profile.name) },
            confirmButton = {
                TextButton(enabled = !changing, onClick = {
                    changeProfile(AetherProfileChange.Remove(entry)) { deleting = null }
                }) { Text(stringResource(R.string.aether_profile_delete)) }
            },
            dismissButton = {
                TextButton(enabled = !changing, onClick = { deleting = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }

    ScreenColumn {
        CrumbBar(stringResource(R.string.home_tab_connect), onBack = onBack)
        PageTitle(stringResource(R.string.aether_profiles))
        SectionLabel(stringResource(R.string.aether_import_label))
        PlainField(input, "aether-profile-input") { input = it.take(AetherProfile.MAX_SUBSCRIPTION_BYTES) }
        PrimaryButton(
            stringResource(importLabel),
            Modifier.fillMaxWidth().testTag("aether-profile-import"),
            enabled = input.isNotBlank() && !importing,
        ) { importProfiles(input) }
        if (library.hasSubscription) {
            OutlineButton(stringResource(R.string.aether_subscription_refresh), enabled = !importing) {
                importProfiles(null)
            }
        }
        if (library.hiddenCount > 0) {
            OutlineButton(stringResource(R.string.aether_profile_restore, library.hiddenCount), enabled = !changing) {
                changeProfile(AetherProfileChange.RestoreHidden)
            }
        }
        if (report.isNotEmpty()) Note(report)
        if (active != null) {
            SectionLabel(stringResource(R.string.aether_profile_selected, active.name))
            if (active.usesDifferentFingerprint) Note(stringResource(R.string.aether_fingerprint_differs, active.fingerprint))
            if (active.psiphon) {
                OutlineButton(stringResource(
                    R.string.aether_profile_country,
                    active.region.takeIf(String::isNotEmpty)?.let { countryName(it, locale) }
                        ?: stringResource(R.string.psiphon_region_best),
                ), Modifier.testTag("aether-profile-country")) { showCountries = !showCountries }
                if (showCountries) {
                    val offered = (regions + library.entries.map { it.profile.region })
                        .filter(String::isNotEmpty).distinct().sorted()
                    PsiphonCountries(settings.copy(psiphonRegion = active.region), offered) {
                        onSelect(active.copy(region = it.psiphonRegion))
                        showCountries = false
                    }
                }
            }
            OutlineButton(stringResource(R.string.aether_use_manual), Modifier.testTag("aether-profile-manual")) {
                onSelect(null)
            }
        }
        if (shared != null) {
            val exportTitle = stringResource(R.string.aether_export_profile)
            OutlineButton(exportTitle, Modifier.testTag("aether-profile-export")) {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, shared.toLink())
                context.startActivity(Intent.createChooser(send, exportTitle))
            }
        }
        if (library.entries.isNotEmpty()) {
            SectionLabel(stringResource(R.string.aether_choose_profile))
            AetherCard(Modifier.testTag("aether-profile-list")) {
                Column(Modifier.padding(6.dp)) {
                    library.entries.forEachIndexed { index, entry ->
                        val profile = entry.profile
                        val country = when {
                            !profile.psiphon -> ""
                            profile.region.isEmpty() -> stringResource(R.string.psiphon_region_best)
                            else -> countryName(profile.region, locale)
                        }
                        val subtitle = listOfNotNull(
                            stringResource(profile.transport.label), country.takeIf(String::isNotEmpty),
                            stringResource(if (entry.subscribed) R.string.aether_profile_subscription else R.string.aether_profile_local),
                        ).joinToString(" · ")
                        key(entry) {
                            OptionRow(
                                code = null,
                                title = profile.name,
                                subtitle = subtitle,
                                selected = active == profile,
                                tag = "aether-profile-$index",
                                trailing = {
                                    AetherProfileMenu(entry, changing, onEdit = { editing = entry }, onRemove = {
                                        if (entry.subscribed) changeProfile(AetherProfileChange.Remove(entry))
                                        else deleting = entry
                                    })
                                },
                                onClick = {
                                    onSelect(profile)
                                    showCountries = false
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AetherProfileMenu(entry: AetherProfileEntry, busy: Boolean, onEdit: () -> Unit, onRemove: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val description = stringResource(R.string.aether_profile_actions, entry.profile.name)
    val colors = AetherTheme.colors
    Box {
        IconButton(
            onClick = { expanded = true },
            enabled = !busy,
            modifier = Modifier.semantics { contentDescription = description },
        ) {
            Canvas(Modifier.size(24.dp)) {
                val tint = if (busy) colors.text3 else colors.text
                for (step in -1..1) {
                    drawCircle(tint, radius = 2.dp.toPx(), center = Offset(center.x, center.y + step * 6.dp.toPx()))
                }
            }
        }
        DropdownMenu(
            expanded = expanded, onDismissRequest = { expanded = false }, containerColor = colors.ink3,
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(if (entry.subscribed) R.string.aether_profile_copy_edit else R.string.aether_profile_edit), color = colors.text) },
                onClick = { expanded = false; onEdit() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(if (entry.subscribed) R.string.aether_profile_hide else R.string.aether_profile_delete), color = colors.text) },
                onClick = { expanded = false; onRemove() },
            )
        }
    }
}

@Composable
private fun AetherProfileEditor(
    entry: AetherProfileEntry,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (AetherProfile) -> Unit,
) {
    val profile = entry.profile
    val defaultName = if (entry.subscribed) stringResource(R.string.aether_profile_copy_name, profile.name.take(130)) else profile.name
    var name by rememberSaveable { mutableStateOf(defaultName) }
    var endpoint by rememberSaveable { mutableStateOf(profile.endpoint) }
    var sni by rememberSaveable { mutableStateOf(profile.sni) }
    var region by rememberSaveable { mutableStateOf(profile.region) }
    var transport by rememberSaveable { mutableStateOf(profile.transport) }
    val validated = remember(profile, name, endpoint, sni, region, transport) {
        val address = if (endpoint.isBlank()) "" else EndpointAddress.normalize(endpoint)
        if (name.isBlank() || address == null) null else {
            val edited = profile.copy(
                name = name.trim(), endpoint = address, sni = sni.trim(), region = region.trim(), transport = transport,
            )
            AetherProfile.parse(edited.toLink())
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(if (entry.subscribed) R.string.aether_profile_copy_edit else R.string.aether_profile_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it.take(160) }, label = { Text(stringResource(R.string.aether_profile_name)) }, singleLine = true)
                OutlinedTextField(endpoint, { endpoint = it.take(100) }, label = { Text(stringResource(R.string.aether_profile_endpoint)) }, singleLine = true)
                OutlinedTextField(sni, { sni = it.take(253) }, label = { Text("SNI") }, singleLine = true)
                Row {
                    listOf(TunnelProtocol.AUTO, TunnelProtocol.H2, TunnelProtocol.H3).forEach { choice ->
                        FilterChip(transport == choice, { transport = choice }, label = {
                            Text(if (choice == TunnelProtocol.AUTO) stringResource(choice.label) else choice.wireName.uppercase())
                        })
                    }
                }
                if (profile.psiphon) {
                    OutlinedTextField(region, { region = it.take(2) }, label = { Text(stringResource(R.string.aether_profile_region_code)) }, singleLine = true)
                }
                if (validated == null) Text(stringResource(R.string.aether_profile_invalid))
            }
        },
        confirmButton = {
            TextButton(enabled = validated != null && !busy, onClick = { validated?.let(onSave) }) {
                Text(stringResource(R.string.aether_profile_save))
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}
