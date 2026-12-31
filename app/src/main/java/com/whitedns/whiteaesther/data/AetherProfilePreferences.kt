package com.whitedns.whiteaesther.data

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey

internal val profileLinks = stringPreferencesKey("aether_profile_links")
internal val subscriptionLinks = stringPreferencesKey("aether_subscription_links")
internal val subscriptionUrl = stringPreferencesKey("aether_subscription_url")
internal val selectedProfile = stringPreferencesKey("aether_selected_profile")
internal val hiddenProfileLinks = stringSetPreferencesKey("aether_hidden_profile_links")

private fun Preferences.links(key: Preferences.Key<String>) =
    this[key].orEmpty().lineSequence().filter(String::isNotBlank).toList()

internal fun Preferences.aetherProfileLibrary(): AetherProfileLibrary {
    val hidden = this[hiddenProfileLinks].orEmpty()
    val manual = links(profileLinks).mapNotNull(AetherProfile::parse)
    val subscription = links(subscriptionLinks)
    return AetherProfileLibrary(
        entries = (manual.map { AetherProfileEntry(it, false) } +
            subscription.filterNot(hidden::contains).mapNotNull(AetherProfile::parse)
                .map { AetherProfileEntry(it, true) }).distinctBy(AetherProfileEntry::profile),
        hasSubscription = subscriptionUrl in this,
        hiddenCount = subscription.count(hidden::contains),
    )
}

internal fun MutablePreferences.changeAetherProfile(change: AetherProfileChange): Boolean {
    val active = this[selectedProfile]?.let(AetherProfile::parse)
    fun isSelected(profile: AetherProfile) = active?.copy(region = profile.region) == profile
    when (change) {
        is AetherProfileChange.Save -> {
            val updated = requireNotNull(AetherProfile.parse(change.updated.toLink()))
            val original = change.original?.toLink()
            val manual = links(profileLinks)
            require(original == null || original in manual)
            val changed = if (original == null) manual + updated.toLink()
                else manual.map { if (it == original) updated.toLink() else it }
            val distinct = changed.distinct()
            require(distinct.size <= AetherProfile.MAX_PROFILES)
            this[profileLinks] = distinct.joinToString("\n")
            if (change.original != null && isSelected(change.original)) {
                this[selectedProfile] = updated.toLink()
            }
        }
        is AetherProfileChange.Remove -> {
            val profile = change.entry.profile
            val link = profile.toLink()
            if (change.entry.subscribed) {
                require(link in links(subscriptionLinks))
                this[hiddenProfileLinks] = this[hiddenProfileLinks].orEmpty() + link
            } else {
                val manual = links(profileLinks)
                require(link in manual)
                this[profileLinks] = manual.filterNot { it == link }.joinToString("\n")
            }
            if (isSelected(profile)) remove(selectedProfile)
        }
        AetherProfileChange.RestoreHidden -> remove(hiddenProfileLinks)
    }
    return active?.toLink() != this[selectedProfile]
}
