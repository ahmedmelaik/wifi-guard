package com.melaik.wifiguard.scan

import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI

internal data class UpnpInfo(val name: String?, val manufacturer: String?, val model: String?, val type: String?)

/** UPnP discovery: TVs, consoles, speakers and routers describe themselves in a small XML file. */
internal object Ssdp {
    const val GROUP = "239.255.255.250"
    const val PORT = 1900
    private const val MAX_BYTES = 64 * 1024

    val search: ByteArray = listOf(
        "M-SEARCH * HTTP/1.1",
        "HOST: $GROUP:$PORT",
        "MAN: \"ssdp:discover\"",
        "MX: 2",
        "ST: upnp:rootdevice",
        "",
        "",
    ).joinToString("\r\n").toByteArray()

    fun location(response: String): String? = response.lineSequence()
        .firstOrNull { it.startsWith("location:", ignoreCase = true) }
        ?.substringAfter(':')?.trim()

    /** Reads the description, but only from the device that announced it. */
    fun fetch(location: String, senderIp: String, socket: Socket): UpnpInfo? = socket.use {
        val uri = runCatching { URI(location) }.getOrNull() ?: return null
        if (uri.scheme != "http" || uri.host != senderIp) return null
        val port = if (uri.port > 0) uri.port else 80
        val path = uri.rawPath.orEmpty().ifEmpty { "/" } + (uri.rawQuery?.let { q -> "?$q" } ?: "")
        it.soTimeout = 2_000
        it.connect(InetSocketAddress(senderIp, port), 2_000)
        it.getOutputStream().write("GET $path HTTP/1.0\r\nHost: $senderIp:$port\r\nConnection: close\r\n\r\n".toByteArray())
        val buffer = ByteArray(MAX_BYTES)
        var size = 0
        val deadline = System.nanoTime() + 4_000_000_000L
        while (size < buffer.size && System.nanoTime() < deadline) {
            val n = it.getInputStream().read(buffer, size, buffer.size - size)
            if (n < 0) break
            size += n
        }
        parse(String(buffer, 0, size))
    }

    fun parse(xml: String): UpnpInfo {
        fun tag(name: String) = Regex("<$name>([^<]{1,200})</$name>").find(xml)?.groupValues?.get(1)?.let(::unescape)?.trim()
            ?.takeIf { it.isNotEmpty() }
        return UpnpInfo(tag("friendlyName"), tag("manufacturer"), tag("modelName"), tag("deviceType"))
    }

    private fun unescape(text: String) = text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&apos;", "'").replace("&#39;", "'").replace("&amp;", "&")
}
