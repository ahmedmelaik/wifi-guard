package com.melaik.wifiguard.scan

/**
 * Remembers the devices of one network from scan to scan, so the count does not jump.
 * A sleeping phone can miss a whole scan, so a device leaves only after missing two in a row.
 */
class Roster {
    private class Entry(val device: Device, val misses: Int)

    private val entries = mutableMapOf<String, Entry>()

    /** Takes in the state of a running or finished scan and returns the devices to show. */
    fun update(progress: ScanProgress): List<Device> {
        val now = progress.devices.associateBy { it.ip }
        for ((ip, device) in now) {
            if (device.presence == Presence.ANSWERED) entries[ip] = Entry(merge(entries[ip]?.device, device), 0)
        }
        if (progress.finished) {
            for ((ip, entry) in entries.toList()) {
                // An unsure address that answered before is most likely the same device, ignoring us this time.
                if (ip in now) continue
                if (entry.misses + 1 >= LEAVES_AFTER) {
                    entries -= ip
                } else {
                    entries[ip] = Entry(entry.device.copy(presence = Presence.MISSED), entry.misses + 1)
                }
            }
        }
        return (entries.values.map { it.device } + now.values.filter { it.ip !in entries }).sortedWith(NetworkScanner.DEVICE_ORDER)
    }

    /** Keeps what an earlier scan learned, unless another device has the address now. */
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
        )
    }

    private companion object {
        const val LEAVES_AFTER = 2
    }
}
