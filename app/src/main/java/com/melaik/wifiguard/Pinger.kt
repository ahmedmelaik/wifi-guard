package com.melaik.wifiguard

import android.net.Network
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer

/** Pings a whole network through one socket. Android allows this without root. */
internal object Pinger {
    private const val ROUNDS = 5
    private const val ROUND_MS = 3_000L
    private const val ECHO_REPLY = 0
    private const val TIME_LIMIT_MS = 2_000

    fun ping(network: Network, ips: List<String>, onReply: (String) -> Unit) {
        try {
            val fd = Os.socket(OsConstants.AF_INET, OsConstants.SOCK_DGRAM, OsConstants.IPPROTO_ICMP)
            try {
                network.bindSocket(fd)
                val poll = StructPollfd().apply {
                    this.fd = fd
                    events = OsConstants.POLLIN.toShort()
                }
                val addresses = ips.map(InetAddress::getByName)
                val reply = ByteBuffer.allocate(256)

                fun readReplies(waitMs: Int) {
                    while (Os.poll(arrayOf(poll), waitMs) > 0 && poll.revents.toInt() and OsConstants.POLLIN != 0) {
                        reply.clear()
                        val sender = InetSocketAddress(0)
                        val size = Os.recvfrom(fd, reply, 0, sender)
                        if (size > 0 && reply.get(0).toInt() == ECHO_REPLY) sender.address?.hostAddress?.let(onReply)
                        if (waitMs > 0) return
                    }
                }

                repeat(ROUNDS) { round ->
                    val end = System.nanoTime() + ROUND_MS * 1_000_000L
                    for (address in addresses) {
                        try {
                            Os.sendto(fd, echoRequest(round), 0, address, 0)
                        } catch (_: ErrnoException) {
                            // An earlier address turned out to be empty; the error belongs to that one.
                        }
                        // A short pause, because Wi-Fi drops large bursts of address lookups.
                        Thread.sleep(2)
                        readReplies(0)
                    }
                    while (true) {
                        val left = (end - System.nanoTime()) / 1_000_000L
                        if (left <= 0) break
                        readReplies(left.toInt())
                    }
                }
            } finally {
                Os.close(fd)
            }
        } catch (e: ErrnoException) {
            throw IOException(e)
        }
    }

    /** Milliseconds until [ip] answers one ping, or null when it does not. */
    fun time(network: Network, ip: String): Int? = try {
        val fd = Os.socket(OsConstants.AF_INET, OsConstants.SOCK_DGRAM, OsConstants.IPPROTO_ICMP)
        try {
            network.bindSocket(fd)
            val poll = StructPollfd().apply {
                this.fd = fd
                events = OsConstants.POLLIN.toShort()
            }
            val start = System.nanoTime()
            Os.sendto(fd, echoRequest(0), 0, InetAddress.getByName(ip), 0)
            val answered = Os.poll(arrayOf(poll), TIME_LIMIT_MS) > 0
            val ms = ((System.nanoTime() - start) / 1_000_000L).toInt()
            val reply = ByteBuffer.allocate(256)
            ms.takeIf { answered && Os.recvfrom(fd, reply, 0, InetSocketAddress(0)) > 0 && reply.get(0).toInt() == ECHO_REPLY }
        } finally {
            Os.close(fd)
        }
    } catch (_: ErrnoException) {
        null
    } catch (_: IOException) {
        null
    }

    private fun echoRequest(sequence: Int): ByteBuffer {
        val packet = ByteBuffer.allocate(16)
        packet.put(0, 8)
        packet.putShort(6, sequence.toShort())
        // The kernel fills in the id and the checksum.
        return packet
    }
}
