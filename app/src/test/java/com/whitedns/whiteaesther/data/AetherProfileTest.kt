package com.whitedns.whiteaesther.data

import androidx.datastore.preferences.core.mutablePreferencesOf

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test

class AetherProfileTest {
    @Test fun manualEditAndDeleteUpdateActiveProfile() {
        val original = requireNotNull(AetherProfile.parse(h3))
        val edited = original.copy(name = "Updated", region = "NL")
        val preferences = mutablePreferencesOf(
            profileLinks to original.toLink(),
            selectedProfile to original.copy(region = "US").toLink(),
        )
        assertTrue(preferences.changeAetherProfile(AetherProfileChange.Save(original, edited)))
        assertEquals(edited.toLink(), preferences[selectedProfile])
        val entry = preferences.aetherProfileLibrary().entries.single()
        assertEquals(AetherProfileEntry(edited, false), entry)
        assertTrue(preferences.changeAetherProfile(AetherProfileChange.Remove(entry)))
        assertNull(preferences[selectedProfile])
        assertTrue(preferences.aetherProfileLibrary().entries.isEmpty())
    }

    @Test fun subscriptionCopyHideAndRestorePreserveSource() {
        val original = requireNotNull(AetherProfile.parse(h3))
        val copy = original.copy(name = "Local copy")
        val preferences = mutablePreferencesOf(
            subscriptionUrl to "https://example.test/sub",
            subscriptionLinks to original.toLink(),
            selectedProfile to original.toLink(),
        )
        assertFalse(preferences.changeAetherProfile(AetherProfileChange.Save(null, copy)))
        val subscribed = preferences.aetherProfileLibrary().entries.single { it.subscribed }
        assertTrue(preferences.changeAetherProfile(AetherProfileChange.Remove(subscribed)))
        assertEquals(original.toLink(), preferences[subscriptionLinks])
        assertEquals(1, preferences.aetherProfileLibrary().hiddenCount)
        assertEquals(AetherProfileEntry(copy, false), preferences.aetherProfileLibrary().entries.single())
        preferences[subscriptionLinks] = original.toLink()
        assertEquals(1, preferences.aetherProfileLibrary().entries.size)
        assertFalse(preferences.changeAetherProfile(AetherProfileChange.RestoreHidden))
        assertEquals(2, preferences.aetherProfileLibrary().entries.size)
    }

    private val h2 = "aether://192.0.2.3:443?protocol=masque&scan=balanced&ip=v4&transport=h2" +
        "&sni=chatgpt.com&fingerprint=semi-python#Download"
    private val h3 = "aether://192.0.2.4:1701?protocol=masque&scan=balanced&ip=v4&transport=h3" +
        "&sni=Chess.com&opener=stun&psiphon=chain&psiphon_mode=auto&region=DE#Germany"

    @Test fun profilesDriveTheConnectionAndRoundTrip() {
        val manual = AppSettings(carrier = Carrier.TOR, chain = ChainSettings(enabled = true), upstreamProxy = "saved")
        val direct = requireNotNull(AetherProfile.parse(h2))
        val directSettings = manual.copy(aetherProfile = direct).forConnection()
        assertEquals(TunnelProtocol.H2, directSettings.transport)
        assertEquals("chatgpt.com", directSettings.tlsOptions.masqueSni)
        assertNull(directSettings.secondCarrier)
        assertTrue(direct.usesDifferentFingerprint)

        val country = requireNotNull(AetherProfile.parse(h3)).copy(region = "NL")
        val connected = manual.copy(aetherProfile = country).forConnection()
        assertEquals(Carrier.AETHER, connected.carrier)
        assertEquals(Carrier.PSIPHON, connected.secondCarrier)
        assertEquals("NL", connected.psiphonRegion)
        assertFalse(connected.automaticCarrier)
        assertFalse(connected.chain.enabled)
        assertEquals("", connected.upstreamProxy)
        assertEquals("192.0.2.4:1701", connected.customEndpoint)
        assertEquals(EndpointMode.CUSTOM_ONLY, connected.endpointMode)
        assertEquals(TunnelProtocol.H3, connected.transport)
        assertEquals(MasqueOpener.STUN, connected.tlsOptions.masqueOpener)
        assertEquals(country, AetherProfile.parse(country.toLink()))
        assertEquals(Carrier.TOR, manual.forConnection().carrier)
        assertTrue(manual.chain.enabled)
    }

    @Test fun importAcceptsPlainAndBase64AndRejectsUnsupportedOrSecretFields() {
        val mixed = "$h2\n$h3\n$h2\nss://unsupported"
        val result = AetherProfile.readSubscription(mixed)
        assertEquals(2, result.profiles.size)
        assertEquals(1, result.skipped)
        assertEquals(result, AetherProfile.readSubscription(Base64.getEncoder().encodeToString(mixed.toByteArray())))
        assertNull(AetherProfile.parse(h2.replace("#", "&warp_private_key=secret#")))
        assertNull(AetherProfile.parse(h2.replace("192.0.2.3", "user:secret@192.0.2.3")))
        assertNull(AetherProfile.parse(h2.replace("#", "&transport=h3#")))
        assertNull(AetherProfile.parse(h3.replace("1701", "65536")))
        assertNull(AetherProfile.parse(h3.replace("ip=v4", "ip=v6")))
    }

    @Test fun exportingManualSettingsOnlyIncludesProfileFields() {
        val settings = AppSettings(
            automaticCarrier = false, transport = TunnelProtocol.H2, lanPassword = "lan-secret",
            upstreamProxy = "https://user:proxy-secret@example.org", tlsOptions = TlsOptions(enrollAddress = "192.0.2.2"),
        )
        val link = requireNotNull(AetherProfile.fromSettings(settings)).toLink()
        assertFalse(link.contains("secret"))
        assertFalse(link.contains("192.0.2.2"))
        assertNotNull(AetherProfile.parse(link))
    }

    @Test fun guideSubscriptionThroughTheRealImporter() {
        val url = System.getenv("WHITEAESTHER_TEST_AETHER_SUBSCRIPTION")
        assumeNotNull(url)
        val result = AetherSubscription.fetch(requireNotNull(url))
        assertEquals(56, result.profiles.size)
        assertEquals(0, result.skipped)
        assertEquals(28, result.profiles.count { it.transport == TunnelProtocol.H2 })
        assertEquals(28, result.profiles.count { it.transport == TunnelProtocol.H3 && it.opener == MasqueOpener.STUN })
        assertEquals(54, result.profiles.count(AetherProfile::psiphon))
        assertTrue(result.profiles.any { it.region == "DE" })
        result.profiles.forEach { assertEquals(it, AetherProfile.parse(it.toLink())) }
    }
}
