package com.melaik.wifiguard.info

import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderTest {
    private val json = """{"ip":"203.0.113.24","success":true,"type":"IPv4","country_code":"SA","region":"'Asir","city":"Abha",
        "connection":{"asn":64496,"org":"Example","isp":"Example Telecom","domain":""}}"""

    @Test
    fun readsTheReply() {
        val expected = Provider("Example Telecom", 64496, "SA", "'Asir", "Abha", "203.0.113.24")
        assertEquals(expected, Provider.parse(Provider.body("HTTP/1.1 200 OK\r\nServer: x\r\n\r\n$json")))
        assertEquals(expected, Provider.parse("1f4\r\n$json\r\n0\r\n\r\n"))
    }

    @Test
    fun missingFieldsStayEmpty() {
        val found = Provider.parse("""{"ip":"203.0.113.24","success":true,"city":null,"connection":{"asn":0,"isp":""}}""")
        assertNull(found.name)
        assertNull(found.asn)
        assertNull(found.city)
    }

    @Test
    fun failuresAreReported() {
        assertThrows(IOException::class.java) { Provider.body("HTTP/1.1 429 Too Many Requests\r\n\r\n{}") }
        assertThrows(IOException::class.java) { Provider.parse("""{"success":false,"message":"limit"}""") }
        assertThrows(IOException::class.java) { Provider.parse("<html>") }
    }

    @Test
    fun knowsPublicIpv6AndFlags() {
        fun public(ip: String) = Provider.isPublic(InetAddress.getByName(ip) as Inet6Address)
        assertTrue(public("2a02:9b0::1"))
        assertFalse(public("fe80::1"))
        assertFalse(public("fd00::1"))
        assertEquals("\uD83C\uDDF8\uD83C\uDDE6", flag("SA"))
        assertEquals("", flag("?"))
    }
}
