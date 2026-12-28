package com.melaik.wifiguard.router

import org.json.JSONException
import org.json.JSONObject

/** Older ZTE 4G and 5G routers, such as the MF286, MC801 and MC888. */
class ZteGoformClient(http: RouterHttp) : RouterClient(http) {
    override val brand = "ZTE"
    private val headers get() = mapOf("Referer" to "${http.origin}/index.html", "X-Requested-With" to "XMLHttpRequest")

    override fun recognises(): Boolean = read("wa_inner_version", "LD").has("wa_inner_version")

    override fun signIn(user: String, password: String) {
        val challenge = read("LD").optString("LD")
        val secret = if (challenge.isEmpty()) {
            base64(password)
        } else {
            digest("SHA-256", digest("SHA-256", password).uppercase() + challenge).uppercase()
        }
        when (write("LOGIN", "password" to secret)) {
            "0", "4" -> Unit
            "5" -> fail(RouterProblem.LOCKED)
            else -> fail(RouterProblem.WRONG_PASSWORD)
        }
    }

    override fun devices(): List<RouterDevice> =
        listOf("station_list", "lan_station_list").flatMap { key ->
            read(key).optJSONArray(key)?.objects().orEmpty().mapNotNull {
                val mac = it.optString("mac_addr").uppercase()
                if (mac.isEmpty()) null else RouterDevice(mac, it.text("ip_addr"), it.text("hostname"))
            }
        }

    private fun access(): JSONObject {
        val answer = try {
            JSONObject(http.get("$READ?isTest=false&cmd=queryDeviceAccessControlList", headers).body)
        } catch (_: JSONException) {
            JSONObject()
        }
        // Models that keep the list somewhere else are left alone.
        if (!answer.has("AclMode") || !answer.has("BlackMacList")) fail(RouterProblem.NOT_SUPPORTED)
        return answer
    }

    private fun entries(access: JSONObject): Map<String, String> {
        val names = access.optString("BlackNameList").split(';')
        return access.optString("BlackMacList").split(';').withIndex().filter { it.value.isNotBlank() }
            .associate { (i, mac) -> mac.trim().uppercase() to names.getOrElse(i) { "" } }
    }

    override fun blocked(): Map<String, String?> {
        val access = access()
        return if (access.optString("AclMode") == BLOCK_LIST) entries(access).mapValues { it.value.ifBlank { null } } else emptyMap()
    }

    override fun changeBlock(mac: String, name: String?, block: Boolean) {
        val access = access()
        if (access.optString("AclMode") == ALLOW_LIST) fail(RouterProblem.ALLOW_LIST_ON)
        val entries = if (block) entries(access) + (mac to name.orEmpty().replace(';', ' ')) else entries(access) - mac
        val result = write(
            "setDeviceAccessControlList",
            "AclMode" to BLOCK_LIST,
            "WhiteMacList" to access.optString("WhiteMacList"),
            "BlackMacList" to entries.keys.joinToString(";"),
            "WhiteNameList" to access.optString("WhiteNameList"),
            "BlackNameList" to entries.values.joinToString(";"),
        )
        if (result != "success" && result != "0") fail(RouterProblem.NOT_CONFIRMED)
    }

    private fun read(vararg names: String): JSONObject = try {
        JSONObject(http.get("$READ?isTest=false&multi_data=1&cmd=${names.joinToString("%2C")}", headers).body)
    } catch (_: JSONException) {
        JSONObject()
    }

    private fun write(command: String, vararg fields: Pair<String, String>): String {
        val version = read("wa_inner_version", "cr_version", "RD")
        val sign = version.optString("RD").takeIf { it.isNotEmpty() }?.let { random ->
            val inner = version.optString("wa_inner_version")
            val hash: (String) -> String = if ("MC888" in inner || "MC889" in inner) {
                { digest("SHA-256", it).uppercase() }
            } else {
                { digest("MD5", it) }
            }
            hash(hash(inner + version.optString("cr_version")) + random)
        }
        val body = form("isTest" to "false", "goformId" to command, *fields) + (sign?.let { "&AD=$it" } ?: "")
        return try {
            JSONObject(http.post("/goform/goform_set_cmd_process", body, FORM, headers).body).optString("result")
        } catch (_: JSONException) {
            ""
        }
    }

    private companion object {
        const val READ = "/goform/goform_get_cmd_process"
        const val ALLOW_LIST = "1"
        const val BLOCK_LIST = "2"
    }
}
