package com.melaik.wifiguard.scan

/** Everything the network told us about one address, before it is turned into a [Device]. */
internal data class Clues(
    val announcedName: String? = null,
    val hostName: String? = null,
    val netBios: NetBiosInfo? = null,
    val upnp: UpnpInfo? = null,
    val model: String? = null,
    val services: Set<String> = emptySet(),
    val openPorts: Set<Int> = emptySet(),
    val evidence: Set<Evidence> = emptySet(),
) {
    fun bestName(ip: String): String? = listOf(announcedName, hostName, netBios?.name, upnp?.name)
        .firstNotNullOfOrNull { cleanName(it, ip) }

    fun toDevice(ip: String): Device {
        val name = bestName(ip)
        return Device(
            ip = ip,
            name = name,
            kind = guessKind(name),
            manufacturer = upnp?.manufacturer,
            model = model ?: upnp?.model,
            mac = netBios?.mac,
            ownName = name != null && cleanName(announcedName, ip) != null,
            hostName = cleanName(hostName, ip),
            features = features(),
            evidence = evidence,
        )
    }

    private fun features(): List<String> = listOfNotNull(
        "Google Cast".takeIf { "_googlecast" in services || CAST_PORT in openPorts },
        "Android TV".takeIf { "_androidtvremote2" in services },
        "AirPlay".takeIf { "_airplay" in services || "_raop" in services },
        "Spotify Connect".takeIf { "_spotify-connect" in services },
        "HomeKit".takeIf { "_hap" in services },
    )

    private fun guessKind(name: String?): DeviceKind {
        val text = listOfNotNull(name, hostName, model, upnp?.model, upnp?.manufacturer, upnp?.type)
            .joinToString(" ").lowercase()
        WORDS.firstOrNull { (_, words) -> words.any { Regex("(?<![a-z])$it").containsMatchIn(text) } }?.let { return it.first }
        return when {
            services.any { it in setOf("_ipp", "_printer", "_pdl-datastream") } || 9100 in openPorts -> DeviceKind.PRINTER
            services.any { it in setOf("_googlecast", "_androidtvremote2") } || CAST_PORT in openPorts -> DeviceKind.TV
            62078 in openPorts -> DeviceKind.PHONE
            554 in openPorts -> DeviceKind.CAMERA
            "_hap" in services -> DeviceKind.SMART_HOME
            services.any { it in setOf("_smb", "_workstation", "_ssh") } || netBios != null || 445 in openPorts ->
                DeviceKind.COMPUTER
            "_airplay" in services || "_raop" in services || "_spotify-connect" in services -> DeviceKind.SPEAKER
            else -> DeviceKind.UNKNOWN
        }
    }

    /** A stray ping reply or refused connection can come from the router. These cannot. */
    val isProof: Boolean get() = Evidence.ANNOUNCED in evidence || Evidence.SERVICE in evidence

    companion object {
        /** A device as the router lists it. */
        fun fromRouter(ip: String, name: String?, mac: String): Device =
            Clues(hostName = name, evidence = setOf(Evidence.ROUTER)).toDevice(ip).copy(mac = mac)

        private const val CAST_PORT = 8009

        /** Ports that tell kinds of device apart. */
        val HINT_PORTS = listOf(62078, 445, 554, CAST_PORT, 9100)

        // Checked in order, so the more specific words come first.
        private val WORDS = listOf(
            DeviceKind.PRINTER to listOf("printer", "laserjet", "deskjet", "officejet", "epson", "brother", "pixma"),
            DeviceKind.CONSOLE to listOf("playstation", "ps4", "ps5", "xbox", "nintendo"),
            DeviceKind.CAMERA to listOf("camera", "ipcam", "hikvision", "dahua", "ezviz"),
            DeviceKind.TV to listOf(
                "tv(?![a-z])", "smarttv", "bravia", "chromecast", "roku", "fire ?tv", "appletv", "webos", "mediarenderer",
            ),
            DeviceKind.SPEAKER to listOf("speaker", "sonos", "homepod", "echo", "nest[- ]?(audio|mini|hub)", "google[- ]home"),
            DeviceKind.COMPUTER to listOf(
                "macbook", "imac", "mac-?mini", "laptop", "desktop", "windows", "pc(?![a-z])", "thinkpad", "ubuntu",
            ),
            DeviceKind.PHONE to listOf(
                "iphone", "ipad", "android", "galaxy", "pixel", "redmi", "xiaomi", "poco", "oppo", "realme", "vivo",
                "huawei", "honor", "oneplus", "phone", "tablet", "sm-", "infinix", "tecno", "nokia",
            ),
            DeviceKind.SMART_HOME to listOf("tuya", "sonoff", "shelly", "esp[-_]", "esp32", "tasmota", "bulb", "plug"),
        )

        private val DOMAIN = Regex("\\.(local|lan|home|localdomain|internal|home\\.arpa|router|fritz\\.box)\\.?$", RegexOption.IGNORE_CASE)

        fun cleanName(raw: String?, ip: String): String? {
            val name = raw?.trim()?.trimEnd('.')?.replace(DOMAIN, "") ?: return null
            val isJustTheAddress = name.contains(ip) || name.contains(ip.replace('.', '-')) || name.contains(ip.replace('.', '_'))
            val isId = Regex("[0-9a-fA-F-]{20,}").matches(name)
            return name.takeUnless {
                it.isEmpty() || isJustTheAddress || isId || it.equals("unknown", true) || it.equals("localhost", true)
            }
        }
    }
}
