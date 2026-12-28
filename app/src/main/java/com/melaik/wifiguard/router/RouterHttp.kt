package com.melaik.wifiguard.router

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64

class Reply(val code: Int, val body: String, val headers: Map<String, List<String>>)

/** A small HTTP client that only ever talks to the router and keeps its cookies in memory. */
class RouterHttp(private val host: String, private val port: Int = 80, private val open: (URL) -> HttpURLConnection) {
    private val cookies = LinkedHashMap<String, String>()

    val origin: String get() = if (port == 80) "http://$host" else "http://$host:$port"

    fun get(path: String, headers: Map<String, String> = emptyMap()): Reply = send("GET", path, null, headers)

    fun post(path: String, body: String, type: String, headers: Map<String, String> = emptyMap(), port: Int = this.port): Reply =
        send("POST", path, body, headers + ("Content-Type" to type), port)

    private fun send(method: String, path: String, body: String?, headers: Map<String, String>, port: Int = this.port): Reply {
        val connection = open(URL("http", host, port, path))
        try {
            connection.requestMethod = method
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.useCaches = false
            // A redirect could lead away from the router, and the password must not follow it.
            connection.instanceFollowRedirects = false
            headers.forEach(connection::setRequestProperty)
            if (cookies.isNotEmpty()) {
                connection.setRequestProperty("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
            }
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = connection.responseCode
            val answer = connection.headerFields.filterKeys { it != null }.mapKeys { it.key.lowercase() }
            answer["set-cookie"]?.forEach { line ->
                val pair = line.substringBefore(';')
                cookies[pair.substringBefore('=').trim()] = pair.substringAfter('=', "").trim()
            }
            val stream = if (code >= 400) connection.errorStream else connection.inputStream
            return Reply(code, stream?.use(::readLimited).orEmpty(), answer)
        } catch (e: IllegalArgumentException) {
            throw IOException(e)
        } finally {
            connection.disconnect()
        }
    }

    private fun readLimited(stream: InputStream): String {
        val buffer = ByteArray(MAX_BYTES)
        var size = 0
        while (size < buffer.size) {
            val n = stream.read(buffer, size, buffer.size - size)
            if (n < 0) break
            size += n
        }
        return String(buffer, 0, size)
    }

    private companion object {
        const val TIMEOUT_MS = 6_000
        const val MAX_BYTES = 512 * 1024
    }
}

internal const val FORM = "application/x-www-form-urlencoded; charset=UTF-8"
internal const val JSON = "application/json"

internal fun form(vararg fields: Pair<String, String>): String =
    fields.joinToString("&") { (key, value) -> "$key=${URLEncoder.encode(value, "UTF-8")}" }

internal fun ByteArray.hex(): String = joinToString("") { "%02x".format(it.toInt() and 0xFF) }

internal fun digest(algorithm: String, text: String): String =
    MessageDigest.getInstance(algorithm).digest(text.toByteArray()).hex()

internal fun base64(text: String): String = Base64.getEncoder().encodeToString(text.toByteArray())

internal fun fail(problem: RouterProblem): Nothing = throw RouterException(problem)
