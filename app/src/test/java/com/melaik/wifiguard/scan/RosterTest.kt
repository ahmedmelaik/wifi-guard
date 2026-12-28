package com.melaik.wifiguard.scan

import org.junit.Assert.assertEquals
import org.junit.Test

class RosterTest {
    private val roster = Roster()
    private val router = Device("192.168.1.1", isRouter = true)
    private val tv = Device("192.168.1.9", "Salon", DeviceKind.TV, ownName = true, model = "Chromecast")
    private val phone = Device("192.168.1.20", "Mona-iPhone", DeviceKind.PHONE)

    private fun scan(vararg devices: Device, finished: Boolean = true) =
        roster.update(ScanProgress(devices.toList(), 1, 1, finished, ScanReport("", 0, 0, 0, 0, 0)))

    private fun List<Device>.summary() = map { it.ip.substringAfterLast('.') to it.presence }

    @Test
    fun aSleepingDeviceStaysForOneMissedScan() {
        scan(router, tv, phone)
        assertEquals(listOf("1" to Presence.ANSWERED, "9" to Presence.ANSWERED, "20" to Presence.MISSED), scan(router, tv).summary())
        assertEquals(Presence.ANSWERED, scan(router, tv, phone).last().presence)
        scan(router, tv)
        assertEquals(listOf("1", "9"), scan(router, tv).summary().map { it.first })
    }

    @Test
    fun theListStaysWhileANewScanRuns() {
        scan(router, tv, phone)
        repeat(5) { assertEquals(3, scan(router, finished = false).size) }
        assertEquals(3, scan(router, tv, phone).count { it.presence == Presence.ANSWERED })
    }

    @Test
    fun unsureAddressesComeAndGoButKnownDevicesStay() {
        val quiet = Device("192.168.1.113", presence = Presence.UNSURE)
        assertEquals(Presence.UNSURE, scan(router, tv, quiet).last().presence)
        assertEquals(2, scan(router, tv).size)
        assertEquals(Presence.ANSWERED, scan(router, tv.copy(presence = Presence.UNSURE)).last().presence)
    }

    @Test
    fun aLessCertainNameDoesNotReplaceTheOwnersName() {
        scan(router, tv)
        val later = scan(router, Device("192.168.1.9", "ross", hostName = "ross")).last()
        assertEquals("Salon", later.name)
        assertEquals("ross", later.hostName)
        assertEquals("Chromecast", later.model)
        assertEquals(DeviceKind.TV, later.kind)
    }

    @Test
    fun anotherDeviceAtTheSameAddressStartsFresh() {
        scan(router, tv.copy(mac = "A1:B2:C3:D4:E5:F6"))
        assertEquals("OFFICE-PC", scan(router, Device("192.168.1.9", "OFFICE-PC", mac = "00:11:22:33:44:55")).last().name)
    }
}
