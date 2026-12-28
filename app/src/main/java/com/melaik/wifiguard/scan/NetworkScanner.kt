package com.melaik.wifiguard.scan

import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

/** Creates sockets that are tied to the Wi-Fi network, even when a VPN or mobile data is on. */
interface SocketProvider {
    fun tcp(): Socket
    fun udp(): DatagramSocket

    /** Pings the addresses and reports each one that replies. A round takes about 3 seconds. */
    fun ping(ips: List<String>, rounds: Int, onReply: (String) -> Unit)
}

/** Finds the devices on the local network and reports them as they turn up. */
class NetworkScanner(private val sockets: SocketProvider) {

    /** Addresses in [known] had a device before, so they get a second chance to answer. */
    fun scan(target: ScanTarget, known: Set<String> = emptySet()): Flow<ScanProgress> = channelFlow {
        Run(target, known, channel).execute()
    }.buffer(Channel.CONFLATED).flowOn(Dispatchers.IO)

    private inner class Run(private val target: ScanTarget, private val known: Set<String>, private val out: SendChannel<ScanProgress>) {
        private val clues = ConcurrentHashMap<String, Clues>()
        private val present = ConcurrentHashMap.newKeySet<String>()
        private val unsure = ConcurrentHashMap.newKeySet<String>()
        private val hosts = Ipv4.hosts(target.ownIp, target.prefixLength).filter { it != target.ownIp }
        private val hostSet = hosts.toSet()
        private val checked = AtomicInteger()

        @Volatile
        private var problem: String? = null
        private val reaches = ConcurrentHashMap<String, Reach>()
        private val pinged = ConcurrentHashMap.newKeySet<String>()
        private val network = "${target.ownIp}/${target.prefixLength}"
        @OptIn(ExperimentalCoroutinesApi::class)
        private val sweepPool = Dispatchers.IO.limitedParallelism(SWEEP_THREADS)

        suspend fun execute() {
            coroutineScope { discover(this) }
            publish(finished = true)
        }

        private suspend fun discover(scope: CoroutineScope) {
            present += target.ownIp
            target.gatewayIp?.let { present += it }
            publish(finished = false)

            // Names arrive while the sweep runs; a device that announces itself is present.
            scope.launch { scope.listenMdns() }
            scope.launch { scope.listenSsdp() }
            val ping = scope.launch {
                try {
                    sockets.ping(hosts, PING_ROUNDS) { ip -> if (ip in hostSet && pinged.add(ip)) found(ip, scope, Evidence.PING) }
                } catch (_: IOException) {
                    // Ping is not allowed on every phone. The other methods carry on.
                }
            }
            target.gatewayIp?.let { scope.launch { identify(it) } }

            suspend fun sweep(ips: List<String>) = coroutineScope {
                ips.map { ip ->
                    async(sweepPool) {
                        ensureActive()
                        val reach = probe(ip, SWEEP_PORT, ReachabilityProbe.SWEEP_TIMEOUT_MS)
                        reaches[ip] = reach
                        if (checked.get() < hosts.size) checked.incrementAndGet()
                        if (reach == Reach.ANSWERED) found(ip, scope, Evidence.REPLY) else publish(finished = false)
                    }
                }.awaitAll()
            }
            sweep(hosts)
            // Right after Wi-Fi connects the phone can refuse to send anything, which says nothing about the devices.
            val failed = hosts.filter { reaches[it] == Reach.UNKNOWN }
            if (failed.isNotEmpty()) {
                delay(RETRY_PAUSE_MS)
                sweep(failed)
            }

            if (ReachabilityProbe.silenceIsMeaningful(hosts.count { reaches[it] == Reach.ABSENT }, hosts.size)) {
                // Pings restart the address lookups that silence is judged by, so wait for them to end.
                // Then a device has to stay silent on both ports, or empty addresses would be counted.
                ping.join()
                coroutineScope {
                    hosts.filter { reaches[it] == Reach.SILENT && it !in present }.forEach { ip ->
                        launch(sweepPool) {
                            val again = listOf(CONFIRM_PORT, SWEEP_PORT).map { probe(ip, it, ReachabilityProbe.SWEEP_TIMEOUT_MS) }
                            when {
                                Reach.ANSWERED in again -> found(ip, scope, Evidence.REPLY)
                                // Silence alone does not prove that anything is there.
                                again.all { it == Reach.SILENT } -> {
                                    unsure += ip
                                    scope.launch { identify(ip) }
                                }
                            }
                        }
                    }
                }
            }
            ping.join()
            checkAgain(scope)
        }

        /** One stray reply is not enough to count a device: without proof it has to answer a second time. */
        private suspend fun checkAgain(scope: CoroutineScope) {
            fun doubtful() = present.filter { it != target.ownIp && it != target.gatewayIp && clues[it]?.isProof != true }
            val asked = (doubtful() + known.filter { it in hostSet && it !in present }).distinct()
            if (asked.isEmpty()) return
            val again = ConcurrentHashMap.newKeySet<String>()
            coroutineScope {
                launch {
                    try {
                        sockets.ping(asked, CHECK_ROUNDS) { ip ->
                            if (ip in asked && again.add(ip)) found(ip, scope, Evidence.PING)
                        }
                    } catch (_: IOException) {
                        // As above, the other checks carry on.
                    }
                }
                asked.forEach { ip ->
                    launch(sweepPool) {
                        val answered = CHECK_PORTS.any { probe(ip, it, CHECK_TIMEOUT_MS) == Reach.ANSWERED }
                        if (answered && again.add(ip)) found(ip, scope, Evidence.REPLY)
                    }
                }
            }
            (doubtful() - again).forEach { ip ->
                present -= ip
                unsure += ip
            }
        }

        private val identified = ConcurrentHashMap.newKeySet<String>()

        private fun found(ip: String, scope: CoroutineScope, evidence: Evidence) {
            learn(ip) { it.copy(evidence = it.evidence + evidence) }
            if (present.add(ip)) scope.launch { identify(ip) }
            publish(finished = false)
        }

        private fun proven(ip: String) {
            learn(ip) { it.copy(evidence = it.evidence + Evidence.SERVICE) }
            present += ip
        }

        private fun learn(ip: String, change: (Clues) -> Clues) {
            clues.compute(ip) { _, old -> change(old ?: Clues()) }
        }

        private fun publish(finished: Boolean) {
            val devices = (present + unsure).map { ip ->
                val presence = if (ip in present) Presence.ANSWERED else Presence.UNSURE
                val device = (clues[ip] ?: Clues()).toDevice(ip).copy(presence = presence)
                when (ip) {
                    target.ownIp -> device.copy(name = target.ownName, ownName = true, kind = DeviceKind.PHONE, isThisPhone = true)
                    target.gatewayIp -> device.copy(kind = DeviceKind.ROUTER, isRouter = true)
                    else -> device
                }
            }.sortedWith(DEVICE_ORDER)
            val counts = reaches.values.groupingBy { it }.eachCount()
            val report = ScanReport(
                network = network,
                answered = counts[Reach.ANSWERED] ?: 0,
                silent = counts[Reach.SILENT] ?: 0,
                absent = counts[Reach.ABSENT] ?: 0,
                failed = counts[Reach.UNKNOWN] ?: 0,
                pinged = pinged.size,
                problem = problem,
            )
            out.trySend(ScanProgress(devices, checked.get(), hosts.size, finished, report))
        }

        private fun probe(ip: String, port: Int, timeoutMs: Int): Reach = try {
            ReachabilityProbe.check(sockets.tcp(), ip, port, timeoutMs) { problem = ReachabilityProbe.code(it) }
        } catch (e: IOException) {
            problem = ReachabilityProbe.code(e)
            Reach.UNKNOWN
        }

        private fun isPortOpen(ip: String, port: Int): Boolean = try {
            sockets.tcp().use {
                it.connect(InetSocketAddress(ip, port), HINT_TIMEOUT_MS)
                true
            }
        } catch (_: IOException) {
            false
        }

        private suspend fun identify(ip: String) {
            if (!identified.add(ip)) return
            coroutineScope {
                target.gatewayIp?.let { gateway ->
                    launch {
                        val names = reverseLookup(gateway, DNS_PORT, ip, recursive = true)
                        names?.let { name -> learn(ip) { it.copy(hostName = name) } }
                    }
                }
                launch {
                    val name = reverseLookup(ip, MDNS_PORT, ip, recursive = false)
                    // The device's own answer beats the router's, which can be an old lease.
                    name?.let { own ->
                        learn(ip) { it.copy(hostName = own) }
                        proven(ip)
                    }
                }
                launch {
                    ask(ip, NetBios.PORT, NetBios.query()) { data, size -> NetBios.parse(data, size) }
                        ?.let { info ->
                            learn(ip) { it.copy(netBios = info) }
                            proven(ip)
                        }
                }
                launch {
                    val open = Clues.HINT_PORTS.map { port -> async { port.takeIf { isPortOpen(ip, it) } } }.awaitAll().filterNotNull()
                    learn(ip) { it.copy(openPorts = open.toSet()) }
                    if (open.isNotEmpty()) proven(ip)
                }
            }
            publish(finished = false)
        }

        private fun reverseLookup(server: String, port: Int, ip: String, recursive: Boolean): String? {
            val reverse = DnsMessage.reverseName(ip)
            return ask(server, port, DnsMessage.query(listOf(reverse), DnsMessage.PTR, id = 0x5747, recursive = recursive)) { data, size ->
                DnsMessage.parse(data, size)
                    .firstOrNull { it.type == DnsMessage.PTR && it.name.equals(reverse, ignoreCase = true) }
                    ?.text?.firstOrNull()
            }
        }

        private fun <T> ask(ip: String, port: Int, query: ByteArray, read: (ByteArray, Int) -> T?): T? = try {
            sockets.udp().use { socket ->
                socket.soTimeout = ASK_TIMEOUT_MS
                val address = InetAddress.getByName(ip)
                val buffer = ByteArray(4096)
                repeat(2) {
                    socket.send(DatagramPacket(query, query.size, address, port))
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                        if (packet.address == address) return read(buffer, packet.length)
                    } catch (_: SocketTimeoutException) {
                        // Ask once more.
                    }
                }
                null
            }
        } catch (_: IOException) {
            null
        }

        private fun multicast(group: String, port: Int, queries: List<ByteArray>, onReply: (String, ByteArray, Int) -> Unit) {
            try {
                sockets.udp().use { socket ->
                    val address = InetAddress.getByName(group)
                    val buffer = ByteArray(9000)
                    repeat(LISTEN_ROUNDS) {
                        queries.forEach { q -> socket.send(DatagramPacket(q, q.size, address, port)) }
                        val end = System.nanoTime() + LISTEN_ROUND_MS * 1_000_000L
                        while (true) {
                            val left = (end - System.nanoTime()) / 1_000_000L
                            if (left <= 0) break
                            socket.soTimeout = left.toInt().coerceAtLeast(1)
                            val packet = DatagramPacket(buffer, buffer.size)
                            try {
                                socket.receive(packet)
                            } catch (_: SocketTimeoutException) {
                                break
                            }
                            val sender = packet.address.hostAddress
                            if (sender != null && sender in hostSet) onReply(sender, buffer, packet.length)
                        }
                    }
                }
            } catch (_: IOException) {
                // Multicast is blocked on some networks. The sweep still finds the devices.
            }
        }

        private fun CoroutineScope.listenMdns() {
            val queries = MDNS_SERVICES.chunked(5).map { DnsMessage.query(it.map { s -> "$s.local" }, DnsMessage.PTR) }
            multicast(MDNS_GROUP, MDNS_PORT, queries) { sender, data, size ->
                val records = DnsMessage.parse(data, size)
                learn(sender) { it.withMdns(records) }
                found(sender, this, Evidence.ANNOUNCED)
            }
        }

        private fun CoroutineScope.listenSsdp() {
            val seen = mutableSetOf<String>()
            multicast(Ssdp.GROUP, Ssdp.PORT, listOf(Ssdp.search)) { sender, data, size ->
                found(sender, this, Evidence.ANNOUNCED)
                val location = Ssdp.location(String(data, 0, size))
                if (location != null && seen.add(location) && seen.size <= MAX_DESCRIPTIONS) {
                    launch {
                        val info = try {
                            Ssdp.fetch(location, sender, sockets.tcp())
                        } catch (_: IOException) {
                            null
                        }
                        if (info != null) {
                            learn(sender) { if (it.upnp == null) it.copy(upnp = info) else it }
                            publish(finished = false)
                        }
                    }
                }
            }
        }
    }

    internal companion object {
        val DEVICE_ORDER = compareByDescending<Device> { it.isRouter }.thenByDescending { it.isThisPhone }.thenBy { Ipv4.sortKey(it.ip) }

        const val SWEEP_THREADS = 100
        const val SWEEP_PORT = 80
        const val CONFIRM_PORT = 443
        const val PING_ROUNDS = 5
        const val CHECK_ROUNDS = 2
        const val CHECK_TIMEOUT_MS = 2_500
        const val RETRY_PAUSE_MS = 3_000L
        val CHECK_PORTS = listOf(SWEEP_PORT, 62078)
        const val HINT_TIMEOUT_MS = 1_000
        const val ASK_TIMEOUT_MS = 1_200
        const val LISTEN_ROUNDS = 3
        const val LISTEN_ROUND_MS = 1_500L
        const val MAX_DESCRIPTIONS = 60
        const val DNS_PORT = 53
        const val MDNS_PORT = 5353
        const val MDNS_GROUP = "224.0.0.251"

        /** Services whose instance name is the name the owner gave the device. */
        private val NAMED_SERVICES = setOf("_airplay", "_companion-link", "_smb", "_ipp", "_printer", "_device-info", "_workstation", "_androidtvremote2")

        val MDNS_SERVICES = listOf(
            "_googlecast._tcp", "_airplay._tcp", "_raop._tcp", "_companion-link._tcp", "_androidtvremote2._tcp",
            "_ipp._tcp", "_printer._tcp", "_pdl-datastream._tcp", "_spotify-connect._tcp", "_smb._tcp",
            "_workstation._tcp", "_ssh._tcp", "_hap._tcp", "_device-info._tcp",
        )

        fun Clues.withMdns(records: List<DnsRecord>): Clues {
            var result = this
            for (record in records) {
                when (record.type) {
                    DnsMessage.PTR -> {
                        val service = record.name.substringBefore('.')
                        if (!service.startsWith("_")) continue
                        result = result.copy(services = result.services + service)
                        val instance = record.text.first().substringBefore("._").substringBefore(" [")
                        if (service in NAMED_SERVICES && result.announcedName == null) result = result.copy(announcedName = instance)
                    }
                    DnsMessage.TXT -> {
                        val values = record.text.filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
                        // Google Cast keeps the name its owner chose in "fn" and the model in "md".
                        values["fn"]?.takeIf { it.isNotBlank() }?.let { result = result.copy(announcedName = it) }
                        (values["md"] ?: values["model"] ?: values["ty"])?.takeIf { it.isNotBlank() && result.model == null }
                            ?.let { result = result.copy(model = it) }
                    }
                    DnsMessage.SRV -> if (result.hostName == null) result = result.copy(hostName = record.text.first())
                }
            }
            return result
        }
    }
}
