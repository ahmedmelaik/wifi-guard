package com.melaik.wifiguard.info

import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelsTest {
    @Test
    fun frequenciesBecomeChannels() {
        assertEquals(listOf(1, 6, 13, 14, 36, 161, 1), listOf(2412, 2437, 2472, 2484, 5180, 5805, 5955).map(Channels::channel))
    }

    @Test
    fun theQuietestOfTheSeparateChannelsIsSuggested() {
        val report = Channels.analyse(
            listOf(
                NearbyNetwork("mine", 2412, -40, isMine = true),
                NearbyNetwork("a", 2412, -50),
                NearbyNetwork("b", 2437, -60),
                NearbyNetwork("c", 2437, -55),
                NearbyNetwork("d", 2462, -90),
            ),
        ).single()
        assertEquals(11, report.best)
        assertEquals(1, report.mine)
        assertEquals(2, report.channels.first { it.channel == 6 }.networks)
    }

    @Test
    fun nobodyIsSentAwayFromAnEmptyChannel() {
        val report = Channels.analyse(listOf(NearbyNetwork("mine", 5805, -40, isMine = true))).single()
        assertEquals(161, report.best)
    }
}
