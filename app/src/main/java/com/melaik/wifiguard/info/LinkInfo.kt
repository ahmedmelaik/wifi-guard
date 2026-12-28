package com.melaik.wifiguard.info

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.LinkProperties
import android.net.TrafficStats
import android.net.wifi.ScanResult
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

enum class Security(val label: String?) {
    OPEN(null),
    ENHANCED_OPEN("OWE"),
    WEP("WEP"),
    WPA("WPA"),
    WPA2("WPA2"),
    WPA3("WPA3"),
    ENTERPRISE("802.1X"),
}

data class LiveLink(
    /** Null until Android allows the app to know it, which needs the location permission. */
    val name: String? = null,
    val dbm: Int? = null,
    val frequency: Int? = null,
    val linkMbps: Int? = null,
    val security: Security? = null,
    val downPerSecond: Long = 0,
    val upPerSecond: Long = 0,
)

data class PhoneStatus(val cores: Int, val batteryPercent: Int, val usedMemory: Long, val totalMemory: Long)

data class NetworkDetails(
    val ip: String?,
    val prefixLength: Int?,
    val gateway: String?,
    val dns: List<String>,
    val privateDns: Boolean?,
    val domain: String?,
    val interfaceName: String?,
    val mtu: Int?,
)

fun LinkProperties.toDetails(ip: String?, prefixLength: Int?, gateway: String?) = NetworkDetails(
    ip = ip,
    prefixLength = prefixLength,
    gateway = gateway,
    dns = dnsServers.mapNotNull { it.hostAddress },
    privateDns = if (Build.VERSION.SDK_INT >= 28) isPrivateDnsActive else null,
    domain = domains,
    interfaceName = interfaceName,
    mtu = if (Build.VERSION.SDK_INT >= 29) mtu.takeIf { it > 0 } else null,
)

/** Reads what Android knows about the Wi-Fi link and the phone. Nothing here leaves the phone. */
class PhoneInfo(private val context: Context) {
    private val wifi = context.getSystemService(WifiManager::class.java)

    fun canReadNames(): Boolean {
        val allowed = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return allowed && isLocationOn()
    }

    fun isLocationOn(): Boolean = LocationManagerCompat.isLocationEnabled(context.getSystemService(LocationManager::class.java))

    /** One reading a second for as long as someone is looking. */
    fun live(): Flow<LiveLink> = flow {
        var rx = TrafficStats.getTotalRxBytes()
        var tx = TrafficStats.getTotalTxBytes()
        var at = System.nanoTime()
        var first = true
        while (true) {
            val nowRx = TrafficStats.getTotalRxBytes()
            val nowTx = TrafficStats.getTotalTxBytes()
            val now = System.nanoTime()
            val seconds = (now - at) / 1e9
            val base = read()
            emit(
                if (first) base else base.copy(downPerSecond = rate(rx, nowRx, seconds), upPerSecond = rate(tx, nowTx, seconds)),
            )
            first = false
            rx = nowRx
            tx = nowTx
            at = now
            delay(1_000)
        }
    }

    private fun rate(before: Long, after: Long, seconds: Double) = ((after - before) / seconds).toLong().coerceAtLeast(0)

    // The replacement for connectionInfo only exists as a callback on newer versions.
    @Suppress("DEPRECATION")
    fun read(): LiveLink {
        val info = wifi.connectionInfo ?: return LiveLink()
        return LiveLink(
            name = info.ssid?.trim('"')?.takeIf { it.isNotEmpty() && it != WifiManager.UNKNOWN_SSID },
            dbm = info.rssi.takeIf { it in -120..-1 },
            frequency = info.frequency.takeIf { it > 0 },
            linkMbps = info.linkSpeed.takeIf { it > 0 },
            security = security(info),
        )
    }

    private fun security(info: WifiInfo): Security? {
        if (Build.VERSION.SDK_INT >= 31) {
            return when (info.currentSecurityType) {
                WifiInfo.SECURITY_TYPE_OPEN -> Security.OPEN
                WifiInfo.SECURITY_TYPE_OWE -> Security.ENHANCED_OPEN
                WifiInfo.SECURITY_TYPE_WEP -> Security.WEP
                WifiInfo.SECURITY_TYPE_PSK -> Security.WPA2
                WifiInfo.SECURITY_TYPE_SAE -> Security.WPA3
                WifiInfo.SECURITY_TYPE_EAP, WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE,
                WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE_192_BIT,
                -> Security.ENTERPRISE
                else -> null
            }
        }
        val mine = results().firstOrNull { it.BSSID == info.bssid } ?: return null
        return security(mine.capabilities)
    }

    @SuppressLint("MissingPermission")
    private fun results(): List<ScanResult> = if (canReadNames()) wifi.scanResults.orEmpty() else emptyList()

    /** Android limits how often an app may start a scan. The last results stay available. */
    @Suppress("DEPRECATION")
    fun requestNearbyScan() {
        wifi.startScan()
    }

    @Suppress("DEPRECATION")
    fun nearby(): List<NearbyNetwork> {
        val mine = wifi.connectionInfo?.bssid
        return results().map { NearbyNetwork(it.SSID.orEmpty(), it.frequency, it.level, it.BSSID == mine) }
    }

    fun phone(): PhoneStatus {
        val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        return PhoneStatus(
            cores = Runtime.getRuntime().availableProcessors(),
            batteryPercent = context.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY),
            usedMemory = memory.totalMem - memory.availMem,
            totalMemory = memory.totalMem,
        )
    }

    companion object {
        fun security(capabilities: String): Security = when {
            "EAP" in capabilities -> Security.ENTERPRISE
            "SAE" in capabilities && "PSK" !in capabilities -> Security.WPA3
            "WPA2" in capabilities || "RSN" in capabilities -> Security.WPA2
            "WPA" in capabilities -> Security.WPA
            "WEP" in capabilities -> Security.WEP
            "OWE" in capabilities -> Security.ENHANCED_OPEN
            else -> Security.OPEN
        }
    }
}
