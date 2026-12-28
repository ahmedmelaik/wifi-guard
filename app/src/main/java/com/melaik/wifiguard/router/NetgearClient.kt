package com.melaik.wifiguard.router

import java.io.IOException

/** Netgear routers that work with the Nighthawk app. Blocking uses their access control. */
class NetgearClient(http: RouterHttp) : RouterClient(http) {
    override val brand = "Netgear"
    override val defaultUser = "admin"
    internal var ports = listOf(5000, 80)
    private var port = ports.first()

    override fun recognises(): Boolean = http.get("/currentsetting.htm").body.let { "Model=" in it && "Firmware=" in it }

    override fun signIn(user: String, password: String) {
        val login = "<Username>${escape(user)}</Username><Password>${escape(password)}</Password>"
        val oldLogin = "<NewUsername>${escape(user)}</NewUsername><NewPassword>${escape(password)}</NewPassword>"
        for (candidate in ports) {
            port = candidate
            try {
                if (send("DeviceConfig:1", "SOAPLogin", login).ok) return
                if (send("ParentalControl:1", "Authenticate", oldLogin).ok) return
                fail(RouterProblem.WRONG_PASSWORD)
            } catch (e: RouterException) {
                throw e
            } catch (_: IOException) {
                // The service listens on another port on this model.
            }
        }
        fail(RouterProblem.NOT_SUPPORTED)
    }

    private fun attached(): List<List<String>> {
        val answer = send("DeviceInfo:1", "GetAttachDevice")
        if (!answer.ok) fail(RouterProblem.NOT_SUPPORTED)
        val text = parse(answer.body)?.all("NewAttachDevice")?.firstOrNull()?.textContent.orEmpty().replace("&lt;unknown&gt;", "")
        // Each entry is number;address;name;MAC;link;rate;signal;Allow or Block
        return text.split('@').drop(1).map { it.split(';') }.filter { it.size >= 4 }
    }

    override fun devices(): List<RouterDevice> = attached().map {
        RouterDevice(it[3].uppercase(), it[1], it[2].takeIf { name -> name.isNotBlank() && name != "<unknown>" })
    }

    override fun blocked(): Map<String, String?> = attached().filter { it.getOrNull(7).equals("Block", ignoreCase = true) }
        .associate { it[3].uppercase() to it[2].ifBlank { null } }

    override fun changeBlock(mac: String, name: String?, block: Boolean) {
        val row = attached().firstOrNull { it[3].equals(mac, ignoreCase = true) }
        if (row != null && row.size < 8) fail(RouterProblem.NOT_SUPPORTED)
        send("DeviceConfig:1", "ConfigurationStarted", "<NewSessionID>$SESSION</NewSessionID>")
        try {
            if (block) send("DeviceConfig:1", "SetBlockDeviceEnable", "<NewBlockDeviceEnable>1</NewBlockDeviceEnable>")
            val word = if (block) "Block" else "Allow"
            val answer = send(
                "DeviceConfig:1",
                "SetBlockDeviceByMAC",
                "<NewAllowOrBlock>$word</NewAllowOrBlock><NewMACAddress>$mac</NewMACAddress>",
            )
            if (!answer.ok) fail(RouterProblem.NOT_CONFIRMED)
        } finally {
            send("DeviceConfig:1", "ConfigurationFinished", "<NewStatus>ChangesApplied</NewStatus>")
        }
    }

    private class Answer(val ok: Boolean, val body: String)

    private fun send(service: String, method: String, params: String = ""): Answer {
        val urn = "urn:NETGEAR-ROUTER:service:$service"
        val inner = if (method == "Authenticate") "<Authenticate>$params</Authenticate>" else "<M1:$method xmlns:M1=\"$urn\">$params</M1:$method>"
        val body = """<?xml version="1.0" encoding="utf-8" standalone="no"?>
            |<SOAP-ENV:Envelope xmlns:SOAP-ENV="http://schemas.xmlsoap.org/soap/envelope/">
            |<SOAP-ENV:Header><SessionID>$SESSION</SessionID></SOAP-ENV:Header>
            |<SOAP-ENV:Body>$inner</SOAP-ENV:Body></SOAP-ENV:Envelope>
        """.trimMargin()
        val reply = http.post("/soap/server_sa/", body, "text/xml; charset=utf-8", mapOf("SOAPAction" to "$urn#$method"), port)
        val code = Regex("<ResponseCode>\\s*(\\d+)\\s*</ResponseCode>").find(reply.body)?.groupValues?.get(1)?.toInt()
        return Answer(reply.code == 200 && code == 0, reply.body)
    }

    private companion object {
        const val SESSION = "A7D88AE69687E58D9A00"
    }
}
