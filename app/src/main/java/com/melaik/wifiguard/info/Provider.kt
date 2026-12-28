package com.melaik.wifiguard.info

import android.net.Network
import java.io.IOException
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import org.json.JSONException
import org.json.JSONObject

/** The company behind the internet connection, and the address the internet sees. */
data class Provider(
    val name: String?,
    val asn: Int?,
    val countryCode: String?,
    val region: String?,
    val city: String?,
    val ip: String,
    val ipv6: String? = null,
) {
    companion object {
        private const val HOST = "ipwho.is"
        private const val TIMEOUT_MS = 8_000
        private const val MAX_REPLY = 100_000

        /** Asks ipwho.is, which answers about whoever asks. It allows 1,000 requests a day from one address. */
        fun look(network: Network): Provider {
            val addresses = network.getAllByName(HOST)
            // Asked over IPv4 when possible, because the phone already knows its public IPv6 address.
            val address = addresses.firstOrNull { it is Inet4Address } ?: addresses.first()
            val found = parse(body(request(network, address)))
            return found.copy(ipv6 = publicIpv6(network)?.takeIf { it != found.ip })
        }

        private fun request(network: Network, address: InetAddress): String {
            // HttpsURLConnection cannot be told which address to use.
            network.socketFactory.createSocket().use { plain ->
                plain.connect(InetSocketAddress(address, 443), TIMEOUT_MS)
                plain.soTimeout = TIMEOUT_MS
                val socket = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, HOST, 443, true) as SSLSocket
                socket.use {
                    it.startHandshake()
                    if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(HOST, it.session)) throw IOException("Wrong certificate")
                    it.outputStream.write("GET / HTTP/1.0\r\nHost: $HOST\r\nAccept: application/json\r\nUser-Agent: WifiGuard\r\n\r\n".toByteArray())
                    val reply = StringBuilder()
                    val reader = it.inputStream.reader()
                    val buffer = CharArray(4096)
                    while (reply.length < MAX_REPLY) {
                        val n = reader.read(buffer)
                        if (n < 0) break
                        reply.appendRange(buffer, 0, n)
                    }
                    return reply.toString()
                }
            }
        }

        internal fun body(reply: String): String {
            val status = reply.substringBefore("\r\n").split(' ').getOrNull(1)
            if (status != "200") throw IOException("HTTP $status")
            return reply.substringAfter("\r\n\r\n")
        }

        internal fun parse(json: String): Provider = try {
            // From the first brace to the last, in case the server still sends the reply in chunks.
            val root = JSONObject("{" + json.substringAfter('{', "").substringBeforeLast('}', "") + "}")
            if (!root.optBoolean("success", true)) throw IOException(root.optString("message"))
            val connection = root.optJSONObject("connection") ?: JSONObject()
            Provider(
                name = connection.text("isp") ?: connection.text("org"),
                asn = connection.optInt("asn").takeIf { it > 0 },
                countryCode = root.text("country_code"),
                region = root.text("region"),
                city = root.text("city"),
                ip = root.getString("ip"),
            )
        } catch (e: JSONException) {
            throw IOException(e)
        }

        private fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).ifBlank { null }

        /** The address Android would use to reach the IPv6 internet. Connecting a datagram socket sends nothing. */
        private fun publicIpv6(network: Network): String? = try {
            DatagramSocket(null).use { socket ->
                network.bindSocket(socket)
                socket.connect(InetSocketAddress(InetAddress.getByName("2001:4860:4860::8888"), 53))
                (socket.localAddress as? Inet6Address)?.takeIf(::isPublic)?.hostAddress?.substringBefore('%')
            }
        } catch (_: IOException) {
            null
        }

        /** Public IPv6 addresses all start with the bits 001. */
        internal fun isPublic(address: Inet6Address): Boolean = address.address[0].toInt() and 0xE0 == 0x20
    }
}

/** "SA" becomes the Saudi flag. */
internal fun flag(countryCode: String): String =
    if (countryCode.length == 2 && countryCode.all { it in 'A'..'Z' }) {
        countryCode.map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")
    } else {
        ""
    }
