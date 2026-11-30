package com.js8call.example.network

import android.util.Log
import android.os.Handler
import android.os.HandlerThread
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.util.Locale
import kotlin.random.Random

/**
 * Sends heard stations to PSK Reporter over UDP. The packet format is [PskReporterPacket] and the
 * waiting spots are a [PskSpotQueue]; this class only owns the socket and the timers.
 */
class PskReporterClient(
    private val programId: String,
    // Tests point this at a local socket, never at the real service.
    private val host: String = HOST,
    private val port: Int = PORT,
) {
    private val queue = PskSpotQueue(CACHE_TIMEOUT_SECONDS)

    private var handlerThread: HandlerThread? = null
    private var handler: Handler? = null
    private var socket: DatagramSocket? = null
    private var started = false

    private var rxCall = ""
    private var rxGrid = ""
    private var rxAntenna = ""

    private var observationId: Int = Random.nextInt()
    private var sequenceNumber: Int = 0
    private var sendDescriptors: Int = 0
    private var flushCounter: Int = 0

    private val reportRunnable = object : Runnable {
        override fun run() {
            sendReport(false)
            scheduleReport()
        }
    }

    private val descriptorRunnable = object : Runnable {
        override fun run() {
            sendDescriptors = 3
            scheduleDescriptorRefresh()
        }
    }

    fun start() {
        if (started) return
        started = true
        handlerThread = HandlerThread("PskReporter").apply { start() }
        handler = Handler(handlerThread!!.looper)
        handler?.post { ensureSocket() }
        scheduleReport()
        scheduleDescriptorRefresh()
    }

    fun stop(flush: Boolean, discardPending: Boolean = false) {
        if (discardPending) queue.clear()
        val localHandler = handler
        if (localHandler == null) {
            started = false
            return
        }
        localHandler.post {
            if (flush) {
                sendReport(true)
            }
            closeSocket()
        }
        handlerThread?.quitSafely()
        handlerThread = null
        handler = null
        started = false
    }

    fun setLocalStation(call: String, grid: String, antenna: String) {
        val normalizedCall = call.trim().uppercase(Locale.US)
        val normalizedGrid = grid.trim().uppercase(Locale.US)
        val normalizedAntenna = antenna.trim()
        handler?.post {
            rxCall = normalizedCall
            rxGrid = normalizedGrid
            rxAntenna = normalizedAntenna
        }
    }

    fun addSpot(call: String, grid: String, snr: Int, frequencyHz: Long, mode: String, timestampSeconds: Long) {
        if (!started) return
        queue.add(call, grid, snr, frequencyHz, mode, timestampSeconds, System.currentTimeMillis() / 1000)
    }

    private fun scheduleReport() {
        val intervalSec = MIN_SEND_INTERVAL_SECONDS + Random.nextInt(JITTER_MAX_SECONDS + 1)
        handler?.postDelayed(reportRunnable, intervalSec * 1000L)
    }

    private fun scheduleDescriptorRefresh() {
        handler?.postDelayed(descriptorRunnable, DESCRIPTOR_REFRESH_MS)
    }

    private fun ensureSocket() {
        if (socket != null) return
        try {
            val udpSocket = DatagramSocket()
            udpSocket.connect(InetSocketAddress(host, port))
            socket = udpSocket
            sendDescriptors = 3
            Log.d(TAG, "PSKReporter socket opened to $host:$port")
        } catch (e: Exception) {
            Log.w(TAG, "PSKReporter socket error", e)
            socket = null
        }
    }

    private fun closeSocket() {
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        socket = null
    }

    private fun createBaseMessage(): PskReporterPacket.Message =
        PskReporterPacket.newMessage(
            observationId,
            sendDescriptors > 0,
            PskReporterPacket.Station(rxCall, rxGrid, programId, rxAntenna),
        )

    private fun sendReport(flush: Boolean) {
        ensureSocket()
        val udpSocket = socket ?: return
        if (rxCall.isBlank() || rxGrid.isBlank()) return
        if (!flush && queue.isEmpty()) return

        while (true) {
            val message = createBaseMessage()
            val taken = mutableListOf<PskReporterPacket.Spot>()
            while (true) {
                val spot = queue.peek() ?: break
                if (!message.tryAdd(spot)) break
                queue.pop()
                taken.add(spot)
            }

            if (taken.isEmpty()) {
                if (!flush) return
                send(message, udpSocket)
                return
            }

            val shouldSend = flush || message.estimatedLength > PskReporterPacket.MIN_PAYLOAD_LENGTH || queue.isEmpty()
            if (!shouldSend) {
                queue.pushFront(taken)
                return
            }

            send(message, udpSocket)

            if (!flush && queue.isEmpty()) return
            if (!flush && ++flushCounter % FLUSH_INTERVAL == 0) {
                continue
            }
            if (flush && queue.isEmpty()) return
        }
    }

    private fun send(message: PskReporterPacket.Message, udpSocket: DatagramSocket): Boolean {
        val reportCount = message.spotCount
        val payload = message.finish(sequenceNumber + reportCount, (System.currentTimeMillis() / 1000).toInt())
        return try {
            udpSocket.send(DatagramPacket(payload, payload.size))
            if (message.includesDescriptors) sendDescriptors -= 1
            sequenceNumber += reportCount
            Log.d(TAG, "PSKReporter sent ${payload.size} bytes")
            true
        } catch (e: Exception) {
            Log.w(TAG, "PSKReporter send failed", e)
            false
        }
    }

    companion object {
        private const val TAG = "PskReporter"
        private const val HOST = "report.pskreporter.info"
        private const val PORT = 4739
        private const val MIN_SEND_INTERVAL_SECONDS = 600
        private const val JITTER_MAX_SECONDS = 5
        private const val FLUSH_INTERVAL = 125
        private const val CACHE_TIMEOUT_SECONDS = 3600L
        private const val DESCRIPTOR_REFRESH_MS = 60L * 60L * 1000L
    }
}
