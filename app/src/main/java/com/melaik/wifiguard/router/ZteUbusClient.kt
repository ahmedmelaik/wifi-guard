package com.melaik.wifiguard.router

import java.io.IOException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Newer ZTE 5G routers and hotspots, such as the MU5120 (U50 Pro), MU5250 and G5 series. */
class ZteUbusClient(http: RouterHttp) : RouterClient(http) {
    override val brand = "ZTE"
    private var session = NO_SESSION

    override fun recognises(): Boolean = salt() != null

    private fun salt(): String? =
        call("zwrt_web", "web_login_info", session = NO_SESSION)?.optString("zte_web_sault")?.takeIf { it.isNotEmpty() }

    override fun signIn(user: String, password: String) {
        val salt = salt() ?: fail(RouterProblem.NOT_SUPPORTED)
        val hash = digest("SHA-256", digest("SHA-256", password).uppercase() + salt).uppercase()
        val answer = call("zwrt_web", "web_login", JSONObject().put("password", hash), NO_SESSION)
            ?: fail(RouterProblem.WRONG_PASSWORD)
        session = answer.optString("ubus_rpc_session").takeIf { it.isNotEmpty() && answer.optString("result", "0") == "0" }
            ?: fail(RouterProblem.WRONG_PASSWORD)
    }

    override fun devices(): List<RouterDevice> {
        val range = JSONObject().put("start_id", 1).put("end_id", 64)
        return listOf(
            "router_wireless_access_list" to "wireless_access_list_info",
            "router_lan_access_list" to "lan_access_list_info",
        ).flatMap { (method, key) ->
            val list = call("zwrt_router.api", method, range)?.optJSONArray(key) ?: JSONArray()
            list.objects().mapNotNull {
                val mac = it.optString("mac_address").uppercase()
                if (mac.isEmpty()) null else RouterDevice(mac, it.text("ip_address"), it.text("hostname"))
            }
        }
    }

    private class Section(val name: String, val mode: String, val denied: List<String>)

    /** Each network name (2.4 GHz, 5 GHz, guest) has a block list of its own. */
    private fun sections(): List<Section> = SECTIONS.mapNotNull { name ->
        val values = call("uci", "get", JSONObject().put("config", "wireless").put("section", name))?.optJSONObject("values")
        // An answer without a network name is not the settings of a network.
        if (values == null || !values.has("ssid")) return@mapNotNull null
        Section(name, values.optString("macfilter"), values.macList("denymaclist"))
    }.ifEmpty { fail(RouterProblem.NOT_SUPPORTED) }

    override fun blocked(): Map<String, String?> =
        sections().filter { it.mode == "deny" }.flatMap { it.denied }.associateWith { null }

    override fun changeBlock(mac: String, name: String?, block: Boolean) {
        val sections = sections()
        if (sections.any { it.mode == "allow" }) fail(RouterProblem.ALLOW_LIST_ON)
        if (block && sections.any { it.denied.size >= MAX_ENTRIES }) fail(RouterProblem.LIST_FULL)
        val change = JSONObject()
        for (section in sections) {
            val rest = section.denied - mac
            // The router stores its lists in lower case.
            val list = (if (block) rest + mac else rest).map { it.lowercase() }
            change.put(section.name, JSONObject().put("macfilter", "deny").put("denymaclist", JSONArray(list)))
        }
        val answer = call("zwrt_wlan", "set", change) ?: fail(RouterProblem.NOT_CONFIRMED)
        if (answer.has("result") && answer.optString("result") !in setOf("0", "success", "ok", "true")) {
            fail(RouterProblem.NOT_CONFIRMED)
        }
        if (block) disconnect(mac)
    }

    /** The new list also has to reach a device that is already connected. */
    private fun disconnect(mac: String) {
        try {
            call("zwrt_wlan", "kick_macs", JSONObject().put("macs", mac.lowercase()))
            Thread.sleep(confirmPauseMs)
            if (devices().any { it.mac == mac }) call("zwrt_wlan", "reload")
        } catch (_: IOException) {
            // The Wi-Fi is restarting, which disconnects the device as well.
        }
    }

    /** Returns the data of the answer, or null when the router refused the call. */
    private fun call(service: String, method: String, params: JSONObject = JSONObject(), session: String = this.session): JSONObject? {
        val request = JSONArray().put(
            JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "call")
                .put("params", JSONArray().put(session).put(service).put(method).put(params)),
        )
        val headers = mapOf("Z-Mode" to "1", "X-Requested-With" to "XMLHttpRequest", "Origin" to http.origin, "Referer" to "${http.origin}/")
        val reply = http.post("/ubus/?t=${System.currentTimeMillis()}", request.toString(), JSON, headers)
        return try {
            val text = reply.body.trim()
            val answer = if (text.startsWith("[")) JSONArray(text).getJSONObject(0) else JSONObject(text)
            val result = answer.optJSONArray("result")
            if (result == null || result.optInt(0, -1) != 0) null else result.optJSONObject(1) ?: JSONObject()
        } catch (_: JSONException) {
            null
        }
    }

    private companion object {
        const val NO_SESSION = "00000000000000000000000000000000"
        const val MAX_ENTRIES = 64
        val SECTIONS = listOf("main_2g", "main_5g", "main_6g", "guest_2g", "guest_5g", "guest_6g")
    }
}

internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull(::optJSONObject)

internal fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

/** A list option can arrive as an array or as text with spaces between the entries. */
internal fun JSONObject.macList(key: String): List<String> {
    val array = optJSONArray(key)
    val items = if (array != null) (0 until array.length()).map(array::optString) else optString(key).split(' ', ';', ',')
    return items.map { it.trim('\'', ' ').uppercase() }.filter { it.isNotEmpty() }.distinct()
}
