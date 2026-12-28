package com.melaik.wifiguard.scan

import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanTest {
    @Test
    fun hostsLeaveOutNetworkAndBroadcast() {
        val hosts = Ipv4.hosts("192.168.1.77", 24)
        assertEquals(254, hosts.size)
        assertEquals("192.168.1.1", hosts.first())
        assertEquals("192.168.1.254", hosts.last())
        assertEquals(1022, Ipv4.hosts("192.168.5.9", 22).size)
        assertEquals("192.168.4.1", Ipv4.hosts("192.168.5.9", 22).first())
    }

    @Test
    fun hugeNetworksAreNarrowedAroundThePhone() {
        val hosts = Ipv4.hosts("10.20.30.40", 8)
        assertEquals(254, hosts.size)
        assertEquals("10.20.30.1", hosts.first())
    }

    @Test
    fun connectionErrorsAreReadTheWayAndroidWordsThem() {
        val prefix = "failed to connect to /192.168.1.9 (port 80) from /192.168.1.2 (port 4) after 5000ms: isConnected failed: "
        assertEquals(Reach.ANSWERED, ReachabilityProbe.classify(ConnectException(prefix + "ECONNREFUSED (Connection refused)")))
        assertEquals(Reach.ABSENT, ReachabilityProbe.classify(ConnectException(prefix + "EHOSTUNREACH (No route to host)")))
        assertEquals(Reach.ABSENT, ReachabilityProbe.classify(NoRouteToHostException("Host unreachable")))
        assertEquals(Reach.SILENT, ReachabilityProbe.classify(SocketTimeoutException("failed to connect")))
        assertEquals(Reach.UNKNOWN, ReachabilityProbe.classify(IOException("connect failed: ENETUNREACH (Network is unreachable)")))
    }

    @Test
    fun silenceIsIgnoredWhenTheRouterAnswersForEveryone() {
        assertTrue(ReachabilityProbe.silenceIsMeaningful(absent = 240, total = 253))
        assertTrue(!ReachabilityProbe.silenceIsMeaningful(absent = 3, total = 253))
    }

    @Test
    fun readsCompressedDnsAnswers() {
        val question = DnsMessage.query(listOf("5.1.168.192.in-addr.arpa"), DnsMessage.PTR)
        question[7] = 1
        val target = byteArrayOf(5) + "Salon".toByteArray() + byteArrayOf(5) + "local".toByteArray() + byteArrayOf(0)
        val answer = byteArrayOf(0xC0.toByte(), 12, 0, 12, 0, 1, 0, 0, 0, 60, 0, target.size.toByte()) + target
        val records = DnsMessage.parse(question + answer)
        assertEquals(listOf(DnsRecord("5.1.168.192.in-addr.arpa", DnsMessage.PTR, listOf("Salon.local"))), records)
    }

    @Test
    fun damagedDnsPacketsAreIgnored() {
        assertEquals(emptyList<DnsRecord>(), DnsMessage.parse(ByteArray(7) { 0xFF.toByte() }))
        val loop = ByteArray(12) + byteArrayOf(0xC0.toByte(), 12, 0, 12)
        loop[7] = 1
        assertEquals(emptyList<DnsRecord>(), DnsMessage.parse(loop))
    }

    @Test
    fun namesThatOnlyRepeatTheAddressAreDropped() {
        assertNull(Clues.cleanName("192-168-1-5.lan", "192.168.1.5"))
        assertNull(Clues.cleanName("0f8fad5b-d9cb-469f-a165-70867728950e", "192.168.1.5"))
        assertEquals("Galaxy-S24", Clues.cleanName("Galaxy-S24.home.", "192.168.1.5"))
    }

    @Test
    fun kindsComeFromNamesAndOpenPorts() {
        fun kind(name: String? = null, ports: Set<Int> = emptySet()) =
            Clues(hostName = name, openPorts = ports).toDevice("192.168.1.5").kind
        assertEquals(DeviceKind.PHONE, kind("Mona-iPhone"))
        assertEquals(DeviceKind.COMPUTER, kind("DESKTOP-8H2K1"))
        assertEquals(DeviceKind.TV, kind("LG webOS TV"))
        assertEquals(DeviceKind.PHONE, kind(ports = setOf(62078)))
        assertEquals(DeviceKind.PRINTER, kind(ports = setOf(9100)))
        assertEquals(DeviceKind.UNKNOWN, kind("lwip0"))
        val speaker = Clues(announcedName = "Kitchen", model = "Google Nest Mini", services = setOf("_googlecast")).toDevice("192.168.1.5")
        assertEquals(DeviceKind.SPEAKER, speaker.kind)
        assertEquals(listOf("Google Cast"), speaker.features)
    }

    @Test
    fun readsUpnpDescription() {
        val info = Ssdp.parse("<device><friendlyName>Mum &amp; Dad TV</friendlyName><manufacturer>LG</manufacturer></device>")
        assertEquals("Mum & Dad TV", info.name)
        assertEquals("LG", info.manufacturer)
        assertNull(info.model)
    }

    @Test
    fun errorCodesLeaveOutAddresses() {
        val error = ConnectException("failed to connect to /192.168.1.9 (port 7): connect failed: ENONET (Machine is not on the network)")
        assertEquals("ENONET", ReachabilityProbe.code(error))
        assertEquals("IOException", ReachabilityProbe.code(IOException("192.168.1.9")))
    }
}
