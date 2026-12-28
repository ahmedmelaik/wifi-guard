package com.melaik.wifiguard.info

import kotlin.math.abs

enum class Band(val label: String) { GHZ_2("2.4 GHz"), GHZ_5("5 GHz"), GHZ_6("6 GHz") }

data class NearbyNetwork(val name: String, val frequency: Int, val dbm: Int, val isMine: Boolean = false)

data class ChannelLoad(val channel: Int, val networks: Int, val load: Int)

data class BandReport(val band: Band, val channels: List<ChannelLoad>, val best: Int, val mine: Int?)

object Channels {
    fun band(frequency: Int): Band? = when (frequency) {
        in 2400..2500 -> Band.GHZ_2
        in 5150..5900 -> Band.GHZ_5
        in 5925..7125 -> Band.GHZ_6
        else -> null
    }

    fun channel(frequency: Int): Int? = when (band(frequency)) {
        Band.GHZ_2 -> if (frequency == 2484) 14 else (frequency - 2407) / 5
        Band.GHZ_5 -> (frequency - 5000) / 5
        Band.GHZ_6 -> (frequency - 5950) / 5
        null -> null
    }

    /** Adds up how strongly other networks are heard on each channel. Your own network does not count. */
    fun analyse(networks: List<NearbyNetwork>): List<BandReport> = Band.entries.mapNotNull { band ->
        val here = networks.filter { band(it.frequency) == band }
        if (here.isEmpty()) return@mapNotNull null
        val others = here.filter { !it.isMine }
        val seen = here.mapNotNull { channel(it.frequency) }
        val usual = when (band) {
            // These three do not overlap each other.
            Band.GHZ_2 -> listOf(1, 6, 11)
            Band.GHZ_5 -> listOf(36, 40, 44, 48, 149, 153, 157, 161)
            Band.GHZ_6 -> emptyList()
        }
        // A 2.4 GHz network reaches four channels to each side; on the other bands neighbours are apart.
        val reach = if (band == Band.GHZ_2) 5 else 1
        fun load(channel: Int) = others.sumOf { network ->
            val distance = abs(channel(network.frequency)!! - channel)
            if (distance >= reach) 0 else strength(network.dbm) * (reach - distance) / reach
        }
        val loads = (usual + seen).distinct().sorted().map { channel ->
            ChannelLoad(channel, others.count { channel(it.frequency) == channel }, load(channel))
        }
        val mine = here.firstOrNull { it.isMine }?.let { channel(it.frequency) }
        val choices = loads.filter { it.channel in usual }.ifEmpty { loads }
        val quietest = choices.minOf { it.load }
        // Moving is only worth it for a channel that is really quieter.
        val best = choices.firstOrNull { it.channel == mine && it.load == quietest } ?: choices.first { it.load == quietest }
        BandReport(band, loads, best.channel, mine)
    }

    /** 0 for a signal that is barely there, 100 for one next to the router. */
    fun strength(dbm: Int): Int = ((dbm + 95) * 100 / 60).coerceIn(0, 100)
}
