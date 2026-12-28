package com.melaik.wifiguard.router

import java.io.StringReader
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException

/** Huawei 4G and 5G routers and hotspots with the HiLink settings page. */
class HuaweiClient(http: RouterHttp) : RouterClient(http) {
    override val brand = "Huawei"
    override val defaultUser = "admin"
    private val tokens = ArrayDeque<String>()

    override fun recognises(): Boolean {
        val body = http.get("/api/webserver/SesTokInfo").body
        return "<TokInfo>" in body || "<error>" in body && "<code>" in body
    }

    override fun signIn(user: String, password: String) {
        tokens.clear()
        val first = Regex("name=\"csrf_token\" content=\"(\\S+)\"").findAll(http.get("/html/home.html").body + http.get("/").body)
        tokens += first.map { it.groupValues[1] }.toList().distinct()
        if (tokens.isEmpty()) {
            val info = parse(http.get("/api/webserver/SesTokInfo").body)
            // The session arrives in the answer's text on these models, not as a cookie.
            info?.child("TokInfo")?.let { tokens += it }
        }
        val state = read("user/state-login")
        val kind = state.child("password_type") ?: "0"
        val scram = state.child("extern_password_type")?.let { it == "1" } ?: (kind == "4")
        if (scram && signInScram(user, password)) return
        val secret = if (kind == "4") {
            base64(digest("SHA-256", user + base64(digest("SHA-256", password)) + tokens.firstOrNull().orEmpty()))
        } else {
            base64(password)
        }
        val body = "<Username>${escape(user)}</Username><Password>$secret</Password><password_type>$kind</password_type>"
        checkSignIn(write("user/login", body))
    }

    private fun signInScram(user: String, password: String): Boolean {
        val firstNonce = ByteArray(32).also(SecureRandom()::nextBytes).hex()
        val challenge = write(
            "user/challenge_login",
            "<username>${escape(user)}</username><firstnonce>$firstNonce</firstnonce><mode>1</mode>",
        )
        val serverNonce = challenge?.child("servernonce")
        val salt = challenge?.child("salt")
        val rounds = challenge?.child("iterations")?.toIntOrNull()
        if (serverNonce == null || salt == null || rounds == null) {
            if (challenge?.child("code") in LOCKED_CODES) fail(RouterProblem.LOCKED)
            return false
        }
        val proof = clientProof(password, salt, rounds, firstNonce, serverNonce)
        checkSignIn(write("user/authentication_login", "<clientproof>$proof</clientproof><finalnonce>$serverNonce</finalnonce>"))
        return true
    }

    private fun checkSignIn(answer: Element?) {
        if (answer == null) fail(RouterProblem.NOT_SUPPORTED)
        if (answer.tagName == "error") {
            fail(if (answer.child("code") in LOCKED_CODES) RouterProblem.LOCKED else RouterProblem.WRONG_PASSWORD)
        }
    }

    override fun devices(): List<RouterDevice> = read("wlan/host-list").all("Host").mapNotNull { host ->
        val mac = host.child("MacAddress")?.uppercase() ?: return@mapNotNull null
        RouterDevice(mac, host.child("IpAddress")?.split(';')?.firstOrNull { '.' in it }, host.child("HostName"))
    }

    private class Filter(val index: String, val mode: String, val slots: Int, val entries: Map<String, String?>)

    private fun filters(): List<Filter> = read("wlan/multi-macfilter-settings").all("Ssid").mapNotNull { ssid ->
        val slots = ssid.children().mapNotNull { it.tagName.removePrefix("WifiMacFilterMac").toIntOrNull() }
        val index = ssid.child("Index")
        val mode = ssid.child("WifiMacFilterStatus")
        if (index == null || mode == null || slots.isEmpty()) return@mapNotNull null
        val entries = slots.sorted().mapNotNull { i ->
            ssid.child("WifiMacFilterMac$i")?.let { it.uppercase() to ssid.child("wifihostname$i") }
        }
        Filter(index, mode, slots.max() + 1, entries.toMap())
    }.ifEmpty { fail(RouterProblem.NOT_SUPPORTED) }

    override fun blocked(): Map<String, String?> =
        filters().filter { it.mode == BLOCK_LIST }.fold(emptyMap()) { all, filter -> all + filter.entries }

    override fun changeBlock(mac: String, name: String?, block: Boolean) {
        val filters = filters()
        if (filters.any { it.mode == ALLOW_LIST }) fail(RouterProblem.ALLOW_LIST_ON)
        val body = filters.joinToString("", "<Ssids>", "</Ssids>") { filter ->
            val entries = (if (block) filter.entries + (mac to name) else filter.entries - mac).toList()
            if (entries.size > filter.slots) fail(RouterProblem.LIST_FULL)
            val rows = (0 until filter.slots).joinToString("") { i ->
                val (entryMac, entryName) = entries.getOrElse(i) { "" to "" }
                "<WifiMacFilterMac$i>$entryMac</WifiMacFilterMac$i><wifihostname$i>${escape(entryName.orEmpty())}</wifihostname$i>"
            }
            "<Ssid><Index>${filter.index}</Index><WifiMacFilterStatus>$BLOCK_LIST</WifiMacFilterStatus>$rows</Ssid>"
        }
        val answer = write("wlan/multi-macfilter-settings", body)
        if (answer == null || answer.tagName == "error") fail(RouterProblem.NOT_CONFIRMED)
    }

    private fun read(path: String): Element {
        val answer = parse(http.get("/api/$path").body)
        if (answer == null || answer.tagName == "error") fail(RouterProblem.NOT_SUPPORTED)
        return answer
    }

    private fun write(path: String, body: String): Element? {
        // Each token works once. A list of tokens keeps two in reserve at its start.
        val token = if (tokens.size > 1) tokens.removeFirst() else tokens.firstOrNull()
        val headers = token?.let { mapOf("__RequestVerificationToken" to it) }.orEmpty()
        val xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><request>$body</request>"
        val reply = http.post("/api/$path", xml, "application/xml", headers)
        val fresh = listOf("__requestverificationtokenone", "__requestverificationtokentwo", "__requestverificationtoken")
            .flatMap { reply.headers[it].orEmpty() }.flatMap { it.split('#') }.filter { it.isNotBlank() }
        if (fresh.isNotEmpty()) {
            tokens.clear()
            tokens += fresh
        }
        return parse(reply.body)
    }

    internal companion object {
        const val ALLOW_LIST = "1"
        const val BLOCK_LIST = "2"
        val LOCKED_CODES = setOf("108007", "115002")

        /** The router's own variant of SCRAM: key and message are swapped compared to the standard. */
        fun clientProof(password: String, salt: String, rounds: Int, firstNonce: String, serverNonce: String): String {
            val saltBytes = salt.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            val salted = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(PBEKeySpec(password.toCharArray(), saltBytes, rounds, 256)).encoded
            val clientKey = hmac("Client Key".toByteArray(), salted)
            val storedKey = MessageDigest.getInstance("SHA-256").digest(clientKey)
            val signature = hmac("$firstNonce,$serverNonce,$serverNonce".toByteArray(), storedKey)
            return ByteArray(32) { (clientKey[it].toInt() xor signature[it].toInt()).toByte() }.hex()
        }

        private fun hmac(key: ByteArray, message: ByteArray): ByteArray =
            Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(message)
    }
}

internal fun escape(text: String): String =
    text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

internal fun parse(xml: String): Element? = try {
    if ("<!DOCTYPE" in xml) null else DocumentBuilderFactory.newInstance().newDocumentBuilder().apply { setErrorHandler(null) }
        .parse(InputSource(StringReader(xml.trim()))).documentElement
} catch (_: SAXException) {
    null
}

internal fun Element.children(): List<Element> = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }

internal fun Element.child(name: String): String? =
    children().firstOrNull { it.tagName == name }?.textContent?.trim()?.takeIf { it.isNotEmpty() }

internal fun Element.all(name: String): List<Element> =
    getElementsByTagName(name).let { found -> (0 until found.length).mapNotNull { found.item(it) as? Element } }
