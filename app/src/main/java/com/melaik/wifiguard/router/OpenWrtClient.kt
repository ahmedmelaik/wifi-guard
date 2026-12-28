package com.melaik.wifiguard.router

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Routers that run OpenWrt with its web interface. */
class OpenWrtClient(http: RouterHttp) : RouterClient(http) {
    override val brand = "OpenWrt"
    override val defaultUser = "root"
    private var session = NO_SESSION

    override fun recognises(): Boolean {
        val answer = request("session", "access", JSONObject())
        return answer?.optString("jsonrpc") == "2.0" && "LuCI" in http.get("/cgi-bin/luci/").body
    }

    override fun signIn(user: String, password: String) {
        val answer = call("session", "login", JSONObject().put("username", user).put("password", password))
        session = answer?.text("ubus_rpc_session") ?: fail(RouterProblem.WRONG_PASSWORD)
    }

    // Leases outlive the devices they were given to.
    override val listsOnlyConnected = false

    override fun devices(): List<RouterDevice> =
        call("luci-rpc", "getDHCPLeases")?.optJSONArray("dhcp_leases")?.objects().orEmpty().mapNotNull {
            val mac = it.text("macaddr")?.uppercase() ?: return@mapNotNull null
            RouterDevice(mac, it.text("ipaddr"), it.text("hostname"))
        }

    private fun networks(): Map<String, JSONObject> {
        val query = JSONObject().put("config", "wireless").put("type", "wifi-iface")
        val values = call("uci", "get", query)?.optJSONObject("values") ?: fail(RouterProblem.NOT_SUPPORTED)
        return values.keys().asSequence().associateWith(values::getJSONObject)
            .filterValues { it.optString("mode") == "ap" }
            .ifEmpty { fail(RouterProblem.NOT_SUPPORTED) }
    }

    override fun blocked(): Map<String, String?> =
        networks().values.filter { it.optString("macfilter") == "deny" }.flatMap { it.macList("maclist") }.associateWith { null }

    override fun changeBlock(mac: String, name: String?, block: Boolean) {
        val networks = networks()
        if (networks.values.any { it.optString("macfilter") == "allow" }) fail(RouterProblem.ALLOW_LIST_ON)
        for ((section, values) in networks) {
            // A list that is kept while the filter is off must not start to block devices.
            val old = if (values.optString("macfilter") == "deny") values.macList("maclist") - mac else emptyList()
            val change = JSONObject().put("macfilter", "deny").put("maclist", JSONArray(if (block) old + mac else old))
            call("uci", "set", JSONObject().put("config", "wireless").put("section", section).put("values", change))
                ?: fail(RouterProblem.NOT_CONFIRMED)
        }
        call("uci", "commit", JSONObject().put("config", "wireless")) ?: fail(RouterProblem.NOT_CONFIRMED)
    }

    private fun request(service: String, method: String, params: JSONObject): JSONObject? {
        val body = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "call")
            .put("params", JSONArray().put(session).put(service).put(method).put(params))
        return try {
            JSONObject(http.post("/ubus", body.toString(), JSON).body)
        } catch (_: JSONException) {
            null
        }
    }

    private fun call(service: String, method: String, params: JSONObject = JSONObject()): JSONObject? {
        val result = request(service, method, params)?.optJSONArray("result")
        return if (result == null || result.optInt(0, -1) != 0) null else result.optJSONObject(1) ?: JSONObject()
    }

    private companion object {
        const val NO_SESSION = "00000000000000000000000000000000"
    }
}
