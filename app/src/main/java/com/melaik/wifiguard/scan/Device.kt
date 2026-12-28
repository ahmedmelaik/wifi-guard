package com.melaik.wifiguard.scan

enum class DeviceKind { ROUTER, PHONE, COMPUTER, TV, SPEAKER, PRINTER, CAMERA, CONSOLE, SMART_HOME, UNKNOWN }

enum class Presence {
    /** It answered during the last scan. */
    ANSWERED,

    /** It answered earlier, but not in the last scan. Phones do this while they sleep. */
    MISSED,

    /**
     * The address did not answer, and Android did not report it as empty either. That can be a device
     * that ignores strangers or nobody at all, so it is shown apart and never counted.
     */
    UNSURE,
}

/** One thing connected to the Wi-Fi network. Anything we could not learn is null. */
data class Device(
    val ip: String,
    val name: String? = null,
    val kind: DeviceKind = DeviceKind.UNKNOWN,
    val manufacturer: String? = null,
    val model: String? = null,
    val mac: String? = null,
    /** Whether [name] comes from the device itself. The router can remember an old one. */
    val ownName: Boolean = false,
    /** The name on the network, which can differ from the one the owner chose. */
    val hostName: String? = null,
    /** Brand names of what it supports, such as Google Cast. */
    val features: List<String> = emptyList(),
    val presence: Presence = Presence.ANSWERED,
    val isRouter: Boolean = false,
    val isThisPhone: Boolean = false,
)

data class ScanTarget(
    val ownIp: String,
    val prefixLength: Int,
    val gatewayIp: String?,
    val ownName: String,
)

data class ScanProgress(
    val devices: List<Device>,
    val checked: Int,
    val total: Int,
    val finished: Boolean,
    val report: ScanReport,
)

/** How the addresses on the network reacted. Explains a scan that found nobody. */
data class ScanReport(
    val network: String,
    val answered: Int,
    val silent: Int,
    val absent: Int,
    val failed: Int,
    val pinged: Int,
)
