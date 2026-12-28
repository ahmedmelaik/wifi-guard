package com.melaik.wifiguard.scan

enum class DeviceKind { ROUTER, PHONE, COMPUTER, TV, SPEAKER, PRINTER, CAMERA, CONSOLE, SMART_HOME, UNKNOWN }

/** One thing connected to the Wi-Fi network. Anything we could not learn is null. */
data class Device(
    val ip: String,
    val name: String? = null,
    val kind: DeviceKind = DeviceKind.UNKNOWN,
    val manufacturer: String? = null,
    val model: String? = null,
    val mac: String? = null,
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
)
