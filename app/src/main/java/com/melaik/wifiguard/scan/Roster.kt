package com.melaik.wifiguard.scan

/**
 * Remembers the devices of one network from scan to scan, so the list does not start over each time.
 * Only [Presence.ANSWERED] devices count as connected; the rest are shown apart.
 */
class Roster {
    /** [settled] means a finished scan has confirmed the device. */
    private class Entry(val device: Device, val misses: Int, val settled: Boolean)

    private val entries = mutableMapOf<String, Entry>()
    private var others = emptyList<Device>()
    private var scannedOnce = false

    val known: Set<String> get() = entries.keys.toSet()

    /**
     * Takes in the state of a running or finished scan and returns the devices to show.
     * [listed] is what the router says is connected. When it is known, it decides.
     */
    fun update(progress: ScanProgress, listed: List<Device>? = null): List<Device> {
        val found = progress.devices.associateBy { it.ip }
        if (progress.finished) {
            settle(found, listed?.associateBy { it.ip })
            scannedOnce = true
        } else {
            for ((ip, device) in found) {
                // After the first scan, a new address waits for the end of the scan, where stray replies are sorted out.
                if (device.presence == Presence.ANSWERED && (ip in entries || !scannedOnce)) {
                    val old = entries[ip]
                    entries[ip] = Entry(merge(old?.device, device), 0, old?.settled == true)
                }
            }
        }
        return (entries.values.map { it.device } + others.filter { it.ip !in entries }).sortedWith(NetworkScanner.DEVICE_ORDER)
    }

    private fun settle(found: Map<String, Device>, listed: Map<String, Device>?) {
        val connected = found.values
            .filter { it.presence == Presence.ANSWERED && (listed == null || it.ip in listed || it.isRouter || it.isThisPhone) }
            .associateBy { it.ip } + listed.orEmpty().mapValues { (ip, device) -> merge(found[ip], device) }
        for ((ip, device) in connected) entries[ip] = Entry(merge(entries[ip]?.device, device), 0, settled = true)
        for ((ip, entry) in entries.toList()) {
            if (ip in connected) continue
            // One that answered now is missing from the router's list, which is not the same as not answering.
            val answeredNow = found[ip]?.presence == Presence.ANSWERED
            if (!entry.settled || answeredNow || entry.misses + 1 >= LEAVES_AFTER) {
                entries -= ip
            } else {
                entries[ip] = Entry(entry.device.copy(presence = Presence.MISSED), entry.misses + 1, settled = true)
            }
        }
        others = found.values.filter { it.ip !in connected }
            .map { if (it.presence == Presence.ANSWERED) it.copy(presence = Presence.UNLISTED) else it }
    }

    /** Keeps what was learned before, unless another device has the address now. */
    private fun merge(old: Device?, new: Device): Device {
        if (old == null || (old.mac != null && new.mac != null && old.mac != new.mac)) return new
        val keepName = new.name == null || (old.ownName && !new.ownName)
        return new.copy(
            name = if (keepName) old.name else new.name,
            ownName = if (keepName) old.ownName else new.ownName,
            kind = if (new.kind == DeviceKind.UNKNOWN) old.kind else new.kind,
            manufacturer = new.manufacturer ?: old.manufacturer,
            model = new.model ?: old.model,
            mac = new.mac ?: old.mac,
            hostName = new.hostName ?: old.hostName,
            features = (old.features + new.features).distinct(),
            evidence = old.evidence + new.evidence,
            isRouter = old.isRouter || new.isRouter,
            isThisPhone = old.isThisPhone || new.isThisPhone,
        )
    }

    private companion object {
        const val LEAVES_AFTER = 2
    }
}
