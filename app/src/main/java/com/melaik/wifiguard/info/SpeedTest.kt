package com.melaik.wifiguard.info

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

data class SpeedResult(
    val stage: Stage,
    val latencyMs: Int? = null,
    val downMbps: Double? = null,
    val upMbps: Double? = null,
) {
    enum class Stage { LATENCY, DOWNLOAD, UPLOAD, DONE, FAILED }
}

/**
 * Measures the connection against Cloudflare's public speed test server.
 * Each direction stops after a few seconds or at its data limit, because the line may be a paid one.
 */
object SpeedTest {
    const val DOWN_LIMIT = 60_000_000L
    const val UP_LIMIT = 25_000_000L
    private const val SERVER = "https://speed.cloudflare.com"
    private const val MAX_MS = 8_000L
    private const val STREAMS = 3

    fun run(): Flow<SpeedResult> = flow {
        var result = SpeedResult(SpeedResult.Stage.LATENCY)
        emit(result)
        try {
            result = result.copy(stage = SpeedResult.Stage.DOWNLOAD, latencyMs = latency())
            emit(result)
            result = result.copy(downMbps = measure(::download) { emit(result.copy(downMbps = it)) }, stage = SpeedResult.Stage.UPLOAD)
            emit(result)
            result = result.copy(upMbps = measure(::upload) { emit(result.copy(upMbps = it)) }, stage = SpeedResult.Stage.DONE)
            emit(result)
        } catch (_: IOException) {
            emit(result.copy(stage = SpeedResult.Stage.FAILED))
        }
    }.flowOn(Dispatchers.IO)

    private fun open(path: String) = (URL(SERVER + path).openConnection() as HttpURLConnection).apply {
        connectTimeout = 5_000
        readTimeout = 5_000
        useCaches = false
    }

    private fun latency(): Int = (1..6).map {
        val connection = open("/__down?bytes=0")
        val start = System.nanoTime()
        if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
        connection.inputStream.use { it.readBytes() }
        ((System.nanoTime() - start) / 1_000_000).toInt()
        // The first request also sets up the connection, so it is left out.
    }.drop(1).sorted()[2]

    private suspend fun measure(transfer: (AtomicLong, () -> Boolean) -> Unit, onProgress: suspend (Double) -> Unit): Double {
        val bytes = AtomicLong()
        val start = System.nanoTime()
        val end = start + MAX_MS * 1_000_000
        val stopped = AtomicBoolean()
        val threads = List(STREAMS) {
            thread {
                try {
                    transfer(bytes) { !stopped.get() && System.nanoTime() < end }
                } catch (_: IOException) {
                    // What arrived before the error still counts.
                }
            }
        }
        var speed = 0.0
        try {
            while (threads.any { it.isAlive } && System.nanoTime() < end) {
                delay(250)
                speed = bytes.get() * 8 / 1e6 / ((System.nanoTime() - start) / 1e9)
                onProgress(speed)
            }
        } finally {
            stopped.set(true)
        }
        if (bytes.get() == 0L) throw IOException("No data")
        return speed
    }

    private fun download(bytes: AtomicLong, goOn: () -> Boolean) {
        val connection = open("/__down?bytes=${DOWN_LIMIT / STREAMS}")
        try {
            val buffer = ByteArray(64 * 1024)
            connection.inputStream.use {
                while (goOn()) {
                    val n = it.read(buffer)
                    if (n < 0) break
                    bytes.addAndGet(n.toLong())
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun upload(bytes: AtomicLong, goOn: () -> Boolean) {
        val piece = ByteArray(1_000_000)
        var left = UP_LIMIT / STREAMS
        while (goOn() && left > 0) {
            val connection = open("/__up").apply {
                requestMethod = "POST"
                doOutput = true
                setFixedLengthStreamingMode(piece.size)
            }
            try {
                connection.outputStream.use { it.write(piece) }
                if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
                connection.inputStream.use { it.readBytes() }
            } finally {
                connection.disconnect()
            }
            bytes.addAndGet(piece.size.toLong())
            left -= piece.size
        }
    }
}
