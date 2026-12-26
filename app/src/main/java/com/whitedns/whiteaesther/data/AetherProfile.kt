package com.whitedns.whiteaesther.data

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64
import java.util.Locale

data class AetherProfile(
    val name: String,
    val endpoint: String,
    val transport: TunnelProtocol,
    val addresses: AddressFamily,
    val scan: ScanStrategy,
    val sni: String,
    val opener: MasqueOpener,
    val fingerprint: String,
    val psiphon: Boolean,
    val region: String,
    val fragment: Boolean = false,
    val ech: Boolean = false,
) {
    val usesDifferentFingerprint: Boolean get() = fingerprint.isNotEmpty() && fingerprint != "chrome"

    fun toLink(): String {
        val fields = linkedMapOf(
            "protocol" to "masque", "transport" to transport.wireName,
            "scan" to scan.wireName, "ip" to addresses.wireName,
        )
        if (sni.isNotEmpty()) fields["sni"] = sni
        if (opener != MasqueOpener.AUTOMATIC) fields["opener"] = opener.wireName
        if (fingerprint.isNotEmpty()) fields["fingerprint"] = fingerprint
        if (fragment) fields["fragment"] = "1"
        if (ech) fields["ech"] = "1"
        if (psiphon) {
            fields["psiphon"] = "chain"
            fields["psiphon_mode"] = "auto"
            if (region.isNotEmpty()) fields["region"] = region
        }
        val query = fields.entries.joinToString("&") { (key, value) -> "$key=${encode(value)}" }
        return "aether://${endpoint.ifEmpty { "auto" }}?$query#${encode(name)}"
    }

    fun applyTo(settings: AppSettings): AppSettings = settings.copy(
        automaticCarrier = false,
        carrier = Carrier.AETHER,
        secondCarrier = Carrier.PSIPHON.takeIf { psiphon },
        psiphonRegion = region,
        transport = transport,
        addresses = addresses,
        scanStrategy = scan,
        endpointMode = if (endpoint.isEmpty()) EndpointMode.AUTOMATIC else EndpointMode.CUSTOM_ONLY,
        customEndpoint = endpoint,
        customEndpointProtocol = transport.takeIf { endpoint.isNotEmpty() },
        fragmentTls = fragment,
        encryptedHello = ech,
        tlsGroups = "",
        tlsOptions = TlsOptions(masqueSni = sni, masqueOpener = opener),
        chain = settings.chain.copy(enabled = false),
        upstreamProxy = "",
    )

    companion object {
        private const val MAX_LINK = 4096
        const val MAX_SUBSCRIPTION_BYTES = 512 * 1024
        const val MAX_PROFILES = 256
        private val country = Regex("[A-Z]{2}")
        private val dnsName = Regex("(?i)[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)*")
        private val fingerprintName = Regex("[a-z0-9-]{1,40}")
        private val supportedFields = setOf(
            "protocol", "transport", "scan", "ip", "sni", "opener", "fingerprint",
            "psiphon", "psiphon_mode", "region", "fragment", "ech",
        )

        fun parse(input: String): AetherProfile? = runCatching {
            val link = input.trim()
            require(link.length <= MAX_LINK)
            val uri = URI(link.substringBefore('#'))
            require(uri.scheme.equals("aether", ignoreCase = true) && uri.rawUserInfo == null)
            require(uri.rawPath.isNullOrEmpty() || uri.rawPath == "/")
            val host = requireNotNull(uri.host)
            val endpoint = if (host.equals("auto", ignoreCase = true) && uri.port == -1) "" else
                requireNotNull(EndpointAddress.normalize("$host:${uri.port.takeIf { it != -1 } ?: 443}"))
            val fields = mutableMapOf<String, String>()
            for (pair in uri.rawQuery.orEmpty().split('&').filter(String::isNotEmpty)) {
                val key = pair.substringBefore('=')
                require(key in supportedFields && '=' in pair && key !in fields)
                fields[key] = decode(pair.substringAfter('='))
            }
            require(fields["protocol"] == "masque")
            val transport = requireNotNull(TunnelProtocol.entries.firstOrNull {
                it in listOf(TunnelProtocol.AUTO, TunnelProtocol.H2, TunnelProtocol.H3) &&
                    it.wireName == (fields["transport"] ?: "auto")
            })
            val addresses = requireNotNull(AddressFamily.fromWire(fields["ip"] ?: "both"))
            val scan = requireNotNull(ScanStrategy.entries.firstOrNull {
                it.wireName == (fields["scan"] ?: "balanced")
            })
            require(endpoint.isEmpty() || addresses == AddressFamily.DUAL ||
                endpoint.startsWith('[') == (addresses == AddressFamily.V6))
            val sni = fields["sni"].orEmpty()
            require(sni.isEmpty() || (sni.length <= 253 && dnsName.matches(sni)))
            val opener = requireNotNull(MasqueOpener.entries.firstOrNull {
                it.wireName == (fields["opener"] ?: "auto")
            })
            val fingerprint = fields["fingerprint"].orEmpty()
            require(fingerprint.isEmpty() || fingerprintName.matches(fingerprint))
            require(fields["psiphon"] in listOf(null, "off", "chain"))
            require(fields["psiphon_mode"] in listOf(null, "auto"))
            val psiphon = fields["psiphon"] == "chain"
            val region = fields["region"].orEmpty().uppercase(Locale.ROOT).takeUnless { it == "ANYCOUNTRY" }.orEmpty()
            require(region.isEmpty() || (psiphon && country.matches(region)))
            require(fields["fragment"] in listOf(null, "0", "1") && fields["ech"] in listOf(null, "0", "1"))
            val name = decode(link.substringAfter('#', "")).trim().ifEmpty { "Aether" }
            require(name.length <= 160 && name.none(Char::isISOControl))
            AetherProfile(name, endpoint, transport, addresses, scan, sni, opener, fingerprint, psiphon, region,
                fragment = fields["fragment"] == "1", ech = fields["ech"] == "1")
        }.getOrNull()

        fun readSubscription(text: String): AetherProfileImport {
            require(text.length <= MAX_SUBSCRIPTION_BYTES)
            val input = text.trim().removePrefix("\uFEFF")
            val body = if ("://" in input) input else {
                val encoded = input.filterNot(Char::isWhitespace)
                val bytes = runCatching { Base64.getDecoder().decode(encoded) }
                    .getOrElse { Base64.getUrlDecoder().decode(encoded) }
                bytes.toString(Charsets.UTF_8)
            }
            val lines = body.lineSequence().map(String::trim)
                .filter { it.isNotEmpty() && !it.startsWith('#') }.take(MAX_PROFILES + 1).toList()
            require(lines.size <= MAX_PROFILES)
            val parsed = lines.mapNotNull(::parse)
            return AetherProfileImport(parsed.distinct(), lines.size - parsed.size)
        }

        fun fromSettings(settings: AppSettings): AetherProfile? {
            if (settings.automaticCarrier || settings.carrier != Carrier.AETHER ||
                settings.secondCarrier !in listOf(null, Carrier.PSIPHON) || settings.endpointValidationError() != null
            ) return null
            val endpoint = if (settings.endpointMode == EndpointMode.AUTOMATIC) "" else
                EndpointAddress.normalize(settings.customEndpoint) ?: return null
            val psiphon = settings.secondCarrier == Carrier.PSIPHON
            val profile = AetherProfile(
                "Aether", endpoint, settings.transport, settings.addresses, settings.scanStrategy,
                settings.tlsOptions.masqueSni, settings.tlsOptions.masqueOpener, "", psiphon,
                settings.psiphonRegion.takeIf { psiphon }.orEmpty(),
                settings.fragmentTls, settings.encryptedHello,
            )
            return parse(profile.toLink())
        }

        private fun decode(value: String) = URLDecoder.decode(value, "UTF-8")
        private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}

data class AetherProfileImport(val profiles: List<AetherProfile>, val skipped: Int)

data class AetherProfileEntry(val profile: AetherProfile, val subscribed: Boolean)

data class AetherProfileLibrary(
    val entries: List<AetherProfileEntry> = emptyList(),
    val hasSubscription: Boolean = false,
    val hiddenCount: Int = 0,
)

sealed interface AetherProfileChange {
    data class Save(val original: AetherProfile?, val updated: AetherProfile) : AetherProfileChange
    data class Remove(val entry: AetherProfileEntry) : AetherProfileChange
    data object RestoreHidden : AetherProfileChange
}
