package com.melaik.wifiguard.scan

import java.io.ByteArrayOutputStream

internal data class DnsRecord(val name: String, val type: Int, val text: List<String>)

/** The small part of DNS needed to ask for, and read, device names. */
internal object DnsMessage {
    const val A = 1
    const val PTR = 12
    const val TXT = 16
    const val SRV = 33

    fun query(names: List<String>, type: Int, id: Int = 0, recursive: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        fun u16(v: Int) {
            out.write(v ushr 8)
            out.write(v)
        }
        u16(id)
        u16(if (recursive) 0x0100 else 0)
        u16(names.size)
        repeat(3) { u16(0) }
        for (name in names) {
            for (label in name.split(".").filter { it.isNotEmpty() }) {
                val bytes = label.toByteArray()
                out.write(bytes.size)
                out.write(bytes)
            }
            out.write(0)
            u16(type)
            u16(1)
        }
        return out.toByteArray()
    }

    fun reverseName(ip: String): String = ip.split(".").reversed().joinToString(".") + ".in-addr.arpa"

    /** Returns the records of a response, or an empty list if the packet is damaged. */
    fun parse(data: ByteArray, length: Int = data.size): List<DnsRecord> = try {
        Reader(data, length).records()
    } catch (_: IndexOutOfBoundsException) {
        emptyList()
    }

    private class Reader(private val data: ByteArray, private val length: Int) {
        private var pos = 0

        private fun u8(at: Int): Int {
            if (at < 0 || at >= length) throw IndexOutOfBoundsException()
            return data[at].toInt() and 0xFF
        }

        private fun u16(): Int = ((u8(pos) shl 8) or u8(pos + 1)).also { pos += 2 }

        fun records(): List<DnsRecord> {
            pos = 4
            val questions = u16()
            val count = u16() + u16() + u16()
            repeat(questions) {
                name()
                pos += 4
            }
            return (0 until count).mapNotNull { record() }
        }

        private fun record(): DnsRecord? {
            val name = name()
            val type = u16()
            pos += 6 // class and time to live
            val size = u16()
            val end = pos + size
            if (end > length) throw IndexOutOfBoundsException()
            val text = when (type) {
                A -> if (size == 4) listOf((0..3).joinToString(".") { u8(pos + it).toString() }) else null
                PTR -> listOf(name())
                SRV -> {
                    pos += 6
                    listOf(name())
                }
                TXT -> buildList {
                    while (pos < end) {
                        val n = u8(pos)
                        if (pos + 1 + n > end) break
                        add(String(data, pos + 1, n))
                        pos += 1 + n
                    }
                }
                else -> null
            }
            pos = end
            return text?.let { DnsRecord(name, type, it) }
        }

        private fun name(): String {
            val labels = mutableListOf<String>()
            var at = pos
            var after = -1
            var jumps = 0
            while (true) {
                val n = u8(at)
                if (n == 0) {
                    if (after < 0) after = at + 1
                    break
                }
                if (n and 0xC0 == 0xC0) {
                    if (after < 0) after = at + 2
                    if (++jumps > 20) throw IndexOutOfBoundsException()
                    at = ((n and 0x3F) shl 8) or u8(at + 1)
                } else {
                    u8(at + n)
                    labels += String(data, at + 1, n)
                    at += n + 1
                }
            }
            pos = after
            return labels.joinToString(".")
        }
    }
}
