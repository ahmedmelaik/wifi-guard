package com.melaik.wifiguard.router

import java.net.URLEncoder
import org.json.JSONException
import org.json.JSONObject

/** ASUS routers. Blocking uses the "block internet access" rules of the parental controls. */
class AsusClient(http: RouterHttp) : RouterClient(http) {
    override val brand = "ASUS"
    override val defaultUser = "admin"

    // The router only gives a session to its own apps, which it knows by this name.
    private val headers get() = mapOf("User-Agent" to "asusrouter-Android-DUTUtil-1.0.0.245", "Referer" to "${http.origin}/")

    override fun recognises(): Boolean = "ASUS" in http.get("/Main_Login.asp").body

    override fun signIn(user: String, password: String) {
        val body = form("login_authorization" to base64("$user:$password"))
        val answer = json(http.post("/login.cgi", body, FORM, headers).body)
        if (answer.has("asus_token")) return
        fail(if (answer.optString("error_status") == "7") RouterProblem.LOCKED else RouterProblem.WRONG_PASSWORD)
    }

    override fun devices(): List<RouterDevice> {
        val list = read("get_clientlist()").optJSONObject("get_clientlist") ?: return emptyList()
        return list.keys().asSequence().filter { ':' in it }.mapNotNull { mac ->
            val client = list.optJSONObject(mac) ?: return@mapNotNull null
            if (client.optString("isOnline", "1") == "0") return@mapNotNull null
            RouterDevice(mac.uppercase(), client.text("ip"), client.text("nickName") ?: client.text("name"))
        }.toList()
    }

    private class Rule(val mac: String, val name: String, val type: String, val times: String)

    private fun rules(): Pair<Boolean, List<Rule>> {
        val data = read(KEYS.joinToString("") { "nvram_get($it);" })
        if (!KEYS.all(data::has)) fail(RouterProblem.NOT_SUPPORTED)
        fun column(key: String) = data.optString(key).replace("&#62", ">").replace("&#60", "<").split('>')
        val names = column(NAME)
        val types = column(TYPE)
        val times = column(TIMES)
        val rules = column(MAC).withIndex().filter { it.value.isNotBlank() }.map { (i, mac) ->
            Rule(mac.uppercase(), names.getOrElse(i) { "" }, types.getOrElse(i) { "0" }, times.getOrElse(i) { "" })
        }
        return (data.optString(ON) == "1") to rules
    }

    override fun blocked(): Map<String, String?> {
        val (on, rules) = rules()
        return if (on) rules.filter { it.type == ALWAYS }.associate { it.mac to it.name.ifBlank { null } } else emptyMap()
    }

    override fun changeBlock(mac: String, name: String?, block: Boolean) {
        val (_, rules) = rules()
        val old = rules.firstOrNull { it.mac == mac }
        val rest = rules.filter { it.mac != mac }
        if (block && rest.size >= MAX_RULES) fail(RouterProblem.LIST_FULL)
        val cleanName = (name ?: old?.name).orEmpty().filter { it !in "<>&" }.ifBlank { mac }
        val next = if (block) rest + Rule(mac, cleanName, ALWAYS, old?.times?.ifBlank { null } ?: DEFAULT_TIMES) else rest
        val change = JSONObject()
            .put("action_mode", "apply").put("rc_service", "restart_firewall")
            .put(ON, "1")
            .put(MAC, next.joinToString(">") { it.mac })
            .put(NAME, next.joinToString(">") { it.name })
            .put(TYPE, next.joinToString(">") { it.type })
            .put(TIMES, next.joinToString(">") { it.times })
        val answer = json(http.post("/applyapp.cgi", URLEncoder.encode(change.toString(), "UTF-8").replace("+", "%20"), FORM, headers).body)
        if (!answer.has("modify") && !answer.has("run_service")) fail(RouterProblem.NOT_CONFIRMED)
    }

    private fun read(hook: String) = json(http.post("/appGet.cgi", form("hook" to hook), FORM, headers).body)

    private fun json(text: String): JSONObject = try {
        JSONObject(text)
    } catch (_: JSONException) {
        JSONObject()
    }

    private companion object {
        const val ON = "MULTIFILTER_ALL"
        const val MAC = "MULTIFILTER_MAC"
        const val NAME = "MULTIFILTER_DEVICENAME"
        const val TYPE = "MULTIFILTER_ENABLE"
        const val TIMES = "MULTIFILTER_MACFILTER_DAYTIME_V2"
        val KEYS = listOf(ON, MAC, NAME, TYPE, TIMES)
        const val ALWAYS = "2"
        const val MAX_RULES = 16
        const val DEFAULT_TIMES = "W03E21000700<W04122000800"
    }
}
