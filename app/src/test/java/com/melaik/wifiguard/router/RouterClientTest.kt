package com.melaik.wifiguard.router

import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs every client against a small stand-in that keeps state the way that router family does. */
class RouterClientTest {
    private var server: ServerSocket? = null

    private class Call(val path: String, val query: String, val body: String, val headers: Map<String, String>) {
        val form = body.split('&').filter { '=' in it }
            .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
    }

    private fun serve(answer: (Call, MutableMap<String, String>) -> String?): () -> RouterHttp {
        val started = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            try {
                while (true) started.accept().use { reply(it, answer) }
            } catch (_: SocketException) {
                // The test is over and closed the server.
            }
        }
        server = started
        return { RouterHttp("127.0.0.1", started.localPort) { it.openConnection() as HttpURLConnection } }
    }

    /** One request per connection. */
    private fun reply(socket: Socket, answer: (Call, MutableMap<String, String>) -> String?) {
        val input = socket.getInputStream().buffered()
        fun line() = generateSequence { input.read().takeIf { it >= 0 && it != '\n'.code } }.map { it.toChar() }.joinToString("").trimEnd('\r')
        val uri = URI(line().split(' ').getOrNull(1) ?: return)
        val received = generateSequence { line().takeIf { it.isNotEmpty() } }
            .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        val body = input.readNBytes(received["content-length"]?.toInt() ?: 0).decodeToString()
        val headers = mutableMapOf<String, String>()
        val text = answer(Call(uri.path, uri.rawQuery.orEmpty(), body, received), headers)
        val bytes = (text ?: "not found").toByteArray()
        val head = listOf("HTTP/1.1 ${if (text == null) "404 Not Found" else "200 OK"}", "Content-Length: ${bytes.size}", "Connection: close") +
            headers.map { (key, value) -> "$key: $value" }
        socket.getOutputStream().run {
            write((head.joinToString("\r\n") + "\r\n\r\n").toByteArray() + bytes)
            flush()
        }
    }

    @After
    fun stop() {
        server?.close()
    }

    private fun check(client: RouterClient?, brand: String, user: String = "admin") {
        requireNotNull(client)
        client.confirmPauseMs = 1
        assertEquals(brand, client.brand)
        assertEquals(RouterProblem.WRONG_PASSWORD, assertThrows(RouterException::class.java) { client.signIn(user, "bad") }.problem)
        client.signIn(user, PASSWORD)
        assertEquals("192.168.0.20", client.devices().first { it.mac == GUEST }.ip)
        assertEquals(setOf(OLD), client.blocked().keys)
        client.setBlocked(GUEST.lowercase(), "Guest", true)
        assertEquals("the older entry stays", setOf(OLD, GUEST), client.blocked().keys)
        client.setBlocked(GUEST, "Guest", false)
        assertEquals(setOf(OLD), client.blocked().keys)
    }

    private fun zteUbus(sections: MutableMap<String, JSONObject>, calls: MutableList<String> = mutableListOf(), keepsChanges: Boolean = true) = serve { call, _ ->
        if (call.path != "/ubus/") return@serve null
        val params = JSONArray(call.body).getJSONObject(0).getJSONArray("params")
        val session = params.getString(0)
        val name = params.getString(1) + "." + params.getString(2)
        val args = params.getJSONObject(3)
        calls += name
        val open = name.startsWith("zwrt_web.")
        val data = when {
            !open && session != "abc" -> null
            name == "zwrt_web.web_login_info" -> JSONObject().put("zte_web_sault", "SALT")
            name == "zwrt_web.web_login" -> {
                val good = digest("SHA-256", digest("SHA-256", PASSWORD).uppercase() + "SALT").uppercase()
                if (args.getString("password") == good) JSONObject().put("result", 0).put("ubus_rpc_session", "abc") else JSONObject().put("result", 3)
            }
            name == "zwrt_router.api.router_wireless_access_list" ->
                JSONObject().put("wireless_access_list_info", JSONArray().put(JSONObject().put("mac_address", GUEST).put("ip_address", "192.168.0.20").put("hostname", "guest")))
            name == "zwrt_router.api.router_lan_access_list" -> JSONObject().put("lan_access_list_info", JSONArray())
            name == "uci.get" -> sections[args.getString("section")]?.let { JSONObject().put("values", it) }
            name == "zwrt_wlan.set" -> JSONObject().also {
                if (keepsChanges) for (section in args.keys()) for (key in args.getJSONObject(section).keys()) sections.getValue(section).put(key, args.getJSONObject(section).get(key))
            }
            name == "zwrt_wlan.kick_macs" || name == "zwrt_wlan.reload" -> JSONObject()
            else -> null
        }
        val answer = JSONObject().put("jsonrpc", "2.0").put("id", 1)
        if (data == null) answer.put("error", JSONObject().put("code", -32002)) else answer.put("result", JSONArray().put(0).put(data))
        JSONArray().put(answer).toString()
    }

    private fun section(mode: String, vararg denied: String) =
        JSONObject().put("ssid", "Home").put("macfilter", mode).put("denymaclist", JSONArray(denied.toList()))

    @Test
    fun zteUbusBlocksOnEveryNetworkName() {
        val sections = mutableMapOf("main_2g" to section("deny", OLD.lowercase()), "main_5g" to section("deny", OLD.lowercase()), "guest_2g" to section("deny", OLD.lowercase()))
        val calls = mutableListOf<String>()
        check(RouterClient.detect(zteUbus(sections, calls)), "ZTE")
        assertTrue("still connected after the kick, so the Wi-Fi is reloaded", "zwrt_wlan.reload" in calls)
        assertTrue(sections.values.all { it.getString("macfilter") == "deny" })
    }

    @Test
    fun zteUbusLeavesAnAllowListAlone() {
        val sections = mutableMapOf("main_2g" to section("allow"), "main_5g" to section("allow"))
        val calls = mutableListOf<String>()
        val client = RouterClient.detect(zteUbus(sections, calls))!!
        client.signIn("", PASSWORD)
        assertEquals(RouterProblem.ALLOW_LIST_ON, assertThrows(RouterException::class.java) { client.setBlocked(GUEST, null, true) }.problem)
        assertTrue("zwrt_wlan.set" !in calls)
    }

    @Test
    fun zteUbusReportsAChangeThatDidNotStick() {
        val client = RouterClient.detect(zteUbus(mutableMapOf("main_2g" to section("disable")), keepsChanges = false))!!
        client.confirmPauseMs = 1
        client.signIn("", PASSWORD)
        assertEquals(RouterProblem.NOT_CONFIRMED, assertThrows(RouterException::class.java) { client.setBlocked(GUEST, null, true) }.problem)
    }

    @Test
    fun zteGoform() {
        val acl = mutableMapOf("AclMode" to "2", "BlackMacList" to OLD, "BlackNameList" to "old", "WhiteMacList" to "", "WhiteNameList" to "")
        val http = serve { call, _ ->
            when (call.path) {
                "/goform/goform_get_cmd_process" -> when {
                    "queryDeviceAccessControlList" in call.query -> JSONObject(acl as Map<*, *>).toString()
                    "lan_station_list" in call.query -> """{"lan_station_list":[]}"""
                    "station_list" in call.query -> """{"station_list":[{"mac_addr":"$GUEST","ip_addr":"192.168.0.20","hostname":"g"}]}"""
                    else -> """{"wa_inner_version":"MF286","cr_version":"CR","RD":"rd","LD":"LD"}"""
                }
                "/goform/goform_set_cmd_process" -> when {
                    call.form["AD"] != digest("MD5", digest("MD5", "MF286CR") + "rd") -> """{"result":"failure"}"""
                    call.form["goformId"] == "LOGIN" ->
                        if (call.form["password"] == digest("SHA-256", digest("SHA-256", PASSWORD).uppercase() + "LD").uppercase()) """{"result":"0"}""" else """{"result":"3"}"""
                    else -> {
                        acl.keys.toList().forEach { acl[it] = call.form.getValue(it) }
                        """{"result":"success"}"""
                    }
                }
                else -> null
            }
        }
        check(RouterClient.detect(http), "ZTE")
    }

    @Test
    fun huawei() {
        var filters = "<Ssids><Ssid><Index>0</Index><WifiMacFilterStatus>2</WifiMacFilterStatus>" +
            "<WifiMacFilterMac0>$OLD</WifiMacFilterMac0><wifihostname0>old</wifihostname0>" +
            "<WifiMacFilterMac1></WifiMacFilterMac1><wifihostname1></wifihostname1>" +
            "<WifiMacFilterMac2></WifiMacFilterMac2><wifihostname2></wifihostname2></Ssid></Ssids>"
        var token = 1
        val http = serve { call, headers ->
            val ok = "<response>OK</response>"
            if (call.headers.containsKey("content-type") && call.headers["__requestverificationtoken"] != "t$token") {
                return@serve "<error><code>125003</code></error>"
            }
            if (call.headers.containsKey("content-type")) headers["__RequestVerificationToken"] = "t${++token}"
            when (call.path) {
                "/api/webserver/SesTokInfo" -> "<response><SesInfo>s</SesInfo><TokInfo>t$token</TokInfo></response>"
                "/api/user/state-login" -> "<response><State>-1</State><password_type>4</password_type><extern_password_type>0</extern_password_type></response>"
                "/api/user/login" -> {
                    val good = base64(digest("SHA-256", "admin" + base64(digest("SHA-256", PASSWORD)) + "t${token - 1}"))
                    if (good in call.body) ok else "<error><code>108006</code></error>"
                }
                "/api/wlan/host-list" -> "<response><Hosts><Host><MacAddress>$GUEST</MacAddress><IpAddress>192.168.0.20</IpAddress><HostName>g</HostName></Host></Hosts></response>"
                "/api/wlan/multi-macfilter-settings" ->
                    if ("<request>" in call.body) {
                        filters = call.body.substringAfter("<request>").substringBefore("</request>")
                        ok
                    } else {
                        "<response>$filters</response>"
                    }
                else -> null
            }
        }
        check(RouterClient.detect(http), "Huawei")
    }

    @Test
    fun huaweiScramProof() {
        // Made with the reference client's scram_client_proof.
        assertEquals(SCRAM_PROOF, HuaweiClient.clientProof("secret", "00112233445566778899aabbccddeeff", 100, "aa", "aabb"))
    }

    @Test
    fun xiaomi() {
        val wan = mutableMapOf(GUEST to 1, OLD to 0)
        val http = serve { call, _ ->
            when (call.path) {
                "/cgi-bin/luci/api/xqsystem/init_info" -> """{"routername":"mi","newEncryptMode":1}"""
                "/cgi-bin/luci/api/xqsystem/login" -> {
                    val key = "a2ffa5c9be07488bbb04a3a47d3c5f6a"
                    val good = digest("SHA-256", call.form["nonce"] + digest("SHA-256", PASSWORD + key))
                    if (call.form["password"] == good) """{"code":0,"token":"tok"}""" else """{"code":401}"""
                }
                "/cgi-bin/luci/;stok=tok/api/misystem/devicelist" -> JSONObject().put(
                    "list",
                    JSONArray(wan.map { (mac, on) -> JSONObject("""{"mac":"$mac","name":"n","ip":[{"ip":"192.168.0.20"}],"authority":{"wan":$on}}""") }),
                ).toString()
                "/cgi-bin/luci/;stok=tok/api/xqsystem/set_mac_filter" -> {
                    wan[URLDecoder.decode(call.query.substringAfter("mac=").substringBefore('&'), "UTF-8")] = call.query.substringAfter("wan=").toInt()
                    """{"code":0}"""
                }
                else -> null
            }
        }
        check(RouterClient.detect(http), "Xiaomi")
    }

    @Test
    fun asus() {
        val nvram = mutableMapOf(
            "MULTIFILTER_ALL" to "1",
            "MULTIFILTER_MAC" to OLD,
            "MULTIFILTER_DEVICENAME" to "old",
            "MULTIFILTER_ENABLE" to "2",
            "MULTIFILTER_MACFILTER_DAYTIME_V2" to "W03E21000700<W04122000800",
        )
        val http = serve { call, headers ->
            val signedIn = call.headers["cookie"]?.contains("asus_token=tok") == true
            when (call.path) {
                "/Main_Login.asp" -> "<title>ASUS Login</title>"
                "/login.cgi" -> if (call.form["login_authorization"] == base64("admin:$PASSWORD")) {
                    headers["Set-Cookie"] = "asus_token=tok; HttpOnly;"
                    """{"asus_token":"tok"}"""
                } else {
                    """{"error_status":"3"}"""
                }
                "/appGet.cgi" -> when {
                    !signedIn -> "{}"
                    "get_clientlist" in call.form.getValue("hook") ->
                        """{"get_clientlist":{"maclist":["$GUEST"],"$GUEST":{"ip":"192.168.0.20","name":"g","nickName":"","isOnline":"1"}}}"""
                    else -> JSONObject(nvram.mapValues { it.value.replace(">", "&#62").replace("<", "&#60") }).toString()
                }
                "/applyapp.cgi" -> {
                    val change = JSONObject(URLDecoder.decode(call.body, "UTF-8"))
                    nvram.keys.toList().forEach { nvram[it] = change.getString(it) }
                    """{"modify":"1","run_service":"restart_firewall"}"""
                }
                else -> null
            }
        }
        check(RouterClient.detect(http), "ASUS")
    }

    @Test
    fun netgear() {
        val rules = mutableMapOf(GUEST to "Allow", OLD to "Block")
        val http = serve { call, headers ->
            fun code(n: Int, inner: String = "") = "<Envelope><Body>$inner<ResponseCode>${"%03d".format(n)}</ResponseCode></Body></Envelope>"
            when {
                call.path == "/currentsetting.htm" -> "Firmware=V1\nModel=R7000\n"
                call.path != "/soap/server_sa/" -> null
                "SOAPLogin" in call.body || "Authenticate" in call.body -> if ("<Password>$PASSWORD<" in call.body) {
                    headers["Set-Cookie"] = "sess_id=1"
                    code(0)
                } else {
                    code(401)
                }
                call.headers["cookie"] == null -> code(401)
                "GetAttachDevice" in call.body -> code(
                    0,
                    "<GetAttachDeviceResponse><NewAttachDevice>2@" +
                        rules.entries.joinToString("@") { "1;192.168.0.20;g;${it.key};wireless;72;90;${it.value}" } + "</NewAttachDevice></GetAttachDeviceResponse>",
                )
                "SetBlockDeviceByMAC" in call.body -> {
                    rules[call.body.substringAfter("<NewMACAddress>").substringBefore('<')] = call.body.substringAfter("<NewAllowOrBlock>").substringBefore('<')
                    code(0)
                }
                else -> code(0)
            }
        }
        val client = RouterClient.detect(http) as NetgearClient
        client.ports = listOf(server!!.localPort)
        check(client, "Netgear")
    }

    @Test
    fun openWrt() {
        val radio = JSONObject("""{"mode":"ap","ssid":"Home","macfilter":"deny","maclist":["$OLD"]}""")
        val http = serve { call, _ ->
            if (call.path == "/cgi-bin/luci/") return@serve "<title>LuCI</title>"
            if (call.path != "/ubus") return@serve null
            val params = JSONObject(call.body).getJSONArray("params")
            val name = params.getString(1) + "." + params.getString(2)
            val args = params.getJSONObject(3)
            val data = when {
                name == "session.login" -> if (args.getString("password") == PASSWORD) JSONObject().put("ubus_rpc_session", "abc") else null
                params.getString(0) != "abc" -> null
                name == "luci-rpc.getDHCPLeases" -> JSONObject("""{"dhcp_leases":[{"macaddr":"$GUEST","ipaddr":"192.168.0.20","hostname":"g"}]}""")
                name == "uci.get" -> JSONObject().put("values", JSONObject().put("default_radio0", radio))
                name == "uci.set" -> JSONObject().also { args.getJSONObject("values").let { v -> v.keys().forEach { k -> radio.put(k, v.get(k)) } } }
                else -> JSONObject()
            }
            JSONObject().put("jsonrpc", "2.0").put("result", if (data == null) JSONArray().put(6) else JSONArray().put(0).put(data)).toString()
        }
        check(RouterClient.detect(http), "OpenWrt", "root")
    }

    @Test
    fun unknownRoutersAreNotGuessed() {
        assertNull(RouterClient.detect(serve { _, _ -> "<html>Some router</html>" }))
    }

    private companion object {
        const val PASSWORD = "p@ss word"
        const val GUEST = "AA:BB:CC:DD:EE:20"
        const val OLD = "AA:BB:CC:DD:EE:99"
        const val SCRAM_PROOF = "3d14eeb58936c95a984b4c9d99e0f2218992037599daeec28af38eb396ee2809"
    }
}
