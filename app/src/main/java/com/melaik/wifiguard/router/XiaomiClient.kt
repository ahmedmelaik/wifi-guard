package com.melaik.wifiguard.router

import org.json.JSONException
import org.json.JSONObject

/** Xiaomi and Redmi routers. Blocking takes away a device's internet access. */
class XiaomiClient(http: RouterHttp) : RouterClient(http) {
    override val brand = "Xiaomi"
    private var token = ""

    override fun recognises(): Boolean = info().let { it.has("routername") || it.has("hardware") }

    private fun info() = json(http.get("/cgi-bin/luci/api/xqsystem/init_info").body)

    override fun signIn(user: String, password: String) {
        val algorithm = if (info().optInt("newEncryptMode") == 1) "SHA-256" else "SHA-1"
        val nonce = "0_00:00:00:00:00:00_${System.currentTimeMillis() / 1000}_${(0..999).random()}"
        val secret = digest(algorithm, nonce + digest(algorithm, password + PUBLIC_KEY))
        val body = form("username" to "admin", "logtype" to "2", "password" to secret, "nonce" to nonce)
        token = json(http.post("/cgi-bin/luci/api/xqsystem/login", body, FORM).body).text("token") ?: fail(RouterProblem.WRONG_PASSWORD)
    }

    private fun list(): List<JSONObject> =
        call("misystem/devicelist").optJSONArray("list")?.objects() ?: fail(RouterProblem.NOT_SUPPORTED)

    override fun devices(): List<RouterDevice> = list().filter { it.optInt("online", 1) != 0 }.map {
        val ip = it.optJSONArray("ip")?.optJSONObject(0)?.text("ip") ?: it.text("ip")
        RouterDevice(it.optString("mac").uppercase(), ip, it.text("name"))
    }

    override fun blocked(): Map<String, String?> = list().filter { it.optJSONObject("authority")?.optInt("wan", 1) == 0 }
        .associate { it.optString("mac").uppercase() to it.text("name") }

    override fun changeBlock(mac: String, name: String?, block: Boolean) {
        val device = list().firstOrNull { it.optString("mac").equals(mac, ignoreCase = true) }
        if (device?.optJSONObject("authority")?.has("wan") != true) fail(RouterProblem.NOT_SUPPORTED)
        val answer = call("xqsystem/set_mac_filter?mac=${mac.replace(":", "%3A")}&wan=${if (block) 0 else 1}")
        if (answer.optInt("code", -1) != 0) fail(RouterProblem.NOT_CONFIRMED)
    }

    private fun call(path: String) = json(http.get("/cgi-bin/luci/;stok=$token/api/$path").body)

    private fun json(text: String): JSONObject = try {
        JSONObject(text)
    } catch (_: JSONException) {
        JSONObject()
    }

    private companion object {
        /** The same for every Xiaomi router; it is part of their sign-in page. */
        const val PUBLIC_KEY = "a2ffa5c9be07488bbb04a3a47d3c5f6a"
    }
}
