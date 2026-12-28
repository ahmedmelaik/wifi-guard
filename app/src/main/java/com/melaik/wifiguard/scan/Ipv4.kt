package com.melaik.wifiguard.scan

internal object Ipv4 {
    /** Networks bigger than this are narrowed to the /24 around the phone. */
    const val WIDEST_PREFIX = 22

    fun toInt(ip: String): Int = ip.split(".").also { require(it.size == 4) }
        .fold(0) { acc, part -> (acc shl 8) or part.toInt().also { require(it in 0..255) } }

    fun toText(value: Int): String =
        listOf(24, 16, 8, 0).joinToString(".") { ((value ushr it) and 0xFF).toString() }

    /** Every usable address on the network, without the network and broadcast addresses. */
    fun hosts(ip: String, prefixLength: Int): List<String> {
        val prefix = if (prefixLength < WIDEST_PREFIX) 24 else prefixLength
        if (prefix >= 31) return listOf(ip)
        val size = 1 shl (32 - prefix)
        val network = toInt(ip) and -size
        return (1 until size - 1).map { toText(network + it) }
    }

    fun sortKey(ip: String): Long = toInt(ip).toLong() and 0xFFFFFFFFL
}
