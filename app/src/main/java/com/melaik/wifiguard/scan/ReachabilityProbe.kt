package com.melaik.wifiguard.scan

import java.io.IOException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException

internal enum class Reach {
    /** The device answered, by accepting or by refusing the connection. */
    ANSWERED,

    /** The address resolved on the network, but the device's firewall dropped the connection. */
    SILENT,

    /** Nothing owns this address. */
    ABSENT,

    UNKNOWN,
}

/**
 * Android hides the ARP table from apps, so presence is worked out from how a TCP connection fails.
 * When no device owns an address, the kernel gives up on ARP after about 3 seconds and reports
 * "no route to host". Waiting longer than that separates a missing device from a silent one.
 */
internal object ReachabilityProbe {
    const val SWEEP_TIMEOUT_MS = 5_000

    fun check(socket: Socket, ip: String, port: Int, timeoutMs: Int, onUnknown: (IOException) -> Unit = {}): Reach = try {
        socket.use { it.connect(InetSocketAddress(ip, port), timeoutMs) }
        Reach.ANSWERED
    } catch (e: IOException) {
        classify(e).also { if (it == Reach.UNKNOWN) onUnknown(e) }
    }

    /** The system's code for an error, such as ENONET. The full message would hold addresses. */
    fun code(error: IOException): String =
        generateSequence<Throwable>(error) { it.cause }.take(5).firstNotNullOfOrNull { CODE.find(it.message.orEmpty())?.value }
            ?: error.javaClass.simpleName

    private val CODE = Regex("\\bE[A-Z]{3,}\\b")

    fun classify(error: IOException): Reach {
        val text = generateSequence<Throwable>(error) { it.cause }.take(5).joinToString { it.message.orEmpty() }
        return when {
            text.contains("ECONNREFUSED") || text.contains("Connection refused") -> Reach.ANSWERED
            text.contains("ECONNRESET") || text.contains("Connection reset") -> Reach.ANSWERED
            error is NoRouteToHostException || text.contains("EHOSTUNREACH") || text.contains("No route to host") ||
                text.contains("Host is unreachable") -> Reach.ABSENT
            error is SocketTimeoutException -> Reach.SILENT
            else -> Reach.UNKNOWN
        }
    }

    /**
     * Some routers answer ARP for every address. Silence then means nothing, so it only counts
     * as a device when at least half of the network was clearly empty.
     */
    fun silenceIsMeaningful(absent: Int, total: Int): Boolean = absent * 2 >= total
}
