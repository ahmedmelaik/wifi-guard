package com.melaik.wifiguard

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.provider.Settings
import com.melaik.wifiguard.info.NetworkDetails
import com.melaik.wifiguard.info.toDetails
import com.melaik.wifiguard.scan.ScanTarget
import com.melaik.wifiguard.scan.SocketProvider
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** The Wi-Fi network the phone is on. Equal while the address on that network stays the same. */
data class WifiConnection(val network: Network, val target: ScanTarget, val details: NetworkDetails) {

    val sockets: SocketProvider
        get() = object : SocketProvider {
            override fun tcp(): Socket = network.socketFactory.createSocket()

            override fun udp(): DatagramSocket {
                val socket = DatagramSocket(null)
                try {
                    network.bindSocket(socket)
                    socket.bind(InetSocketAddress(target.ownIp, 0))
                } catch (e: java.io.IOException) {
                    socket.close()
                    throw e
                }
                return socket
            }

            override fun ping(ips: List<String>, rounds: Int, onReply: (String) -> Unit) = Pinger.ping(network, ips, rounds, onReply)
        }
}

/** Emits the current Wi-Fi connection, or null when the phone is not on Wi-Fi. */
fun wifiConnections(context: Context): Flow<WifiConnection?> = callbackFlow {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    val ownName = Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL
    var current: Network? = null

    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
            val target = properties.toScanTarget(ownName) ?: return
            current = network
            trySend(WifiConnection(network, target, properties.toDetails(target.ownIp, target.prefixLength, target.gatewayIp)))
        }

        override fun onLost(network: Network) {
            if (network == current) {
                current = null
                trySend(null)
            }
        }
    }
    // A Wi-Fi network without internet still has devices on it, so internet is not required.
    val request = NetworkRequest.Builder()
        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .build()
    trySend(null)
    manager.registerNetworkCallback(request, callback)
    awaitClose { manager.unregisterNetworkCallback(callback) }
}.distinctUntilChanged()

fun isVpnOn(context: Context): Boolean {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    return manager.getNetworkCapabilities(manager.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
}

private fun LinkProperties.toScanTarget(ownName: String): ScanTarget? {
    val own = linkAddresses.firstOrNull { it.address is Inet4Address && !it.address.isLinkLocalAddress } ?: return null
    val gateway = routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway
    return ScanTarget(
        ownIp = own.address.hostAddress ?: return null,
        prefixLength = own.prefixLength,
        gatewayIp = gateway?.hostAddress?.takeIf { it != "0.0.0.0" },
        ownName = ownName,
    )
}
