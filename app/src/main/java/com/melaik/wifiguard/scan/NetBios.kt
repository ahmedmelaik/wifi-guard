package com.melaik.wifiguard.scan

internal data class NetBiosInfo(val name: String?, val mac: String?)

/** Asks Windows PCs and file servers for their name. The answer also carries the MAC address. */
internal object NetBios {
    const val PORT = 137

    fun query(): ByteArray {
        val header = byteArrayOf(0x57, 0x47, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0)
        val anyName = byteArrayOf(32) + "CK".toByteArray() + ByteArray(30) { 'A'.code.toByte() } + byteArrayOf(0)
        return header + anyName + byteArrayOf(0, 0x21, 0, 1)
    }

    fun parse(data: ByteArray, length: Int): NetBiosInfo? {
        val countAt = 12 + 34 + 10
        if (length <= countAt || data[0] != 0x57.toByte() || data[1] != 0x47.toByte()) return null
        val count = data[countAt].toInt() and 0xFF
        val macAt = countAt + 1 + count * 18
        if (length < macAt + 6) return null
        val name = (0 until count).firstNotNullOfOrNull { i ->
            val at = countAt + 1 + i * 18
            val suffix = data[at + 15].toInt()
            val isGroup = data[at + 16].toInt() and 0x80 != 0
            if (suffix == 0 && !isGroup) String(data, at, 15, Charsets.ISO_8859_1).trim() else null
        }
        val mac = data.copyOfRange(macAt, macAt + 6)
        return NetBiosInfo(
            name = name?.takeIf { it.isNotEmpty() },
            mac = if (mac.all { it.toInt() == 0 }) null else mac.joinToString(":") { "%02X".format(it.toInt() and 0xFF) },
        )
    }
}
