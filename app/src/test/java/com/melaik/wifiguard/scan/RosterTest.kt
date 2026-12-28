package com.melaik.wifiguard.scan

import org.junit.Assert.assertEquals
import org.junit.Test

class RosterTest {
    private val roster = Roster()
    private val router = Device("192.168.1.1", isRouter = true)
    private val tv = Device("192.168.1.9", "Salon", DeviceKind.TV, ownName = true, model = "Chromecast")
    private val phone = Device("192.168.1.20", "Mona-iPhone", DeviceKind.PHONE)

    private fun scan(vararg devices: Device, finished: Boolean = true, listed: List<Device>? = null) =
        roster.update(ScanProgress(devices.toList(), 1, 1, finished, ScanReport("", 0, 0, 0, 0, 0)), listed)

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
    fun unsureAddressesDoNotCountEvenWhenTheyAnsweredBefore() {
        val quiet = Device("192.168.1.113", presence = Presence.UNSURE)
        assertEquals(Presence.UNSURE, scan(router, tv, quiet).last().presence)
        assertEquals(2, scan(router, tv).size)
        assertEquals(Presence.MISSED, scan(router, tv.copy(presence = Presence.UNSURE)).last().presence)
        assertEquals(Presence.UNSURE, scan(router, tv.copy(presence = Presence.UNSURE)).last().presence)
    }

    @Test
    fun aNewAddressWaitsForTheEndOfALaterScan() {
        scan(router, tv)
        assertEquals(2, scan(router, tv, phone, finished = false).size)
        assertEquals(3, scan(router, tv, phone).size)
    }

    @Test
    fun theRoutersListDecides() {
        val me = Device("192.168.1.50", "My phone", ownName = true, isThisPhone = true)
        val stray = Device("192.168.1.113")
        scan(router, me, tv, phone, stray)
        val listed = listOf(Clues.fromRouter("192.168.1.50", "razr", "A1:00:00:00:00:01"), Clues.fromRouter("192.168.1.9", "ross", "A1:00:00:00:00:02"),
            Clues.fromRouter("192.168.1.31", "HONOR-MagicPad2", "A1:00:00:00:00:03"))
        val shown = scan(router, me, tv, stray, listed = listed)
        val connected = shown.filter { it.presence == Presence.ANSWERED }
        assertEquals(listOf("1", "50", "9", "31"), connected.map { it.ip.substringAfterLast('.') })
        assertEquals(listOf(null, "My phone", "Salon", "HONOR-MagicPad2"), connected.map { it.name })
        assertEquals("A1:00:00:00:00:02", connected[2].mac)
        assertEquals(listOf("20" to Presence.MISSED, "113" to Presence.UNLISTED), (shown - connected.toSet()).summary())
    }

    @Test
    fun aFirstScanDoesNotCallAStrayReplyAMissingDevice() {
        scan(router, tv, phone, finished = false)
        val shown = scan(router, tv, phone.copy(presence = Presence.UNSURE), listed = null)
        assertEquals(Presence.UNSURE, shown.last().presence)
        val other = Roster()
        val report = ScanReport("", 0, 0, 0, 0, 0)
        other.update(ScanProgress(listOf(router, tv, phone), 1, 1, false, report))
        val listed = listOf(Clues.fromRouter("192.168.1.9", null, "A1:00:00:00:00:02"))
        assertEquals(Presence.UNLISTED, other.update(ScanProgress(listOf(router, tv, phone), 1, 1, true, report), listed).last().presence)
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
