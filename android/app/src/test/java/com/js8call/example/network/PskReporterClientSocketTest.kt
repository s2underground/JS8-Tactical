package com.js8call.example.network

import com.js8call.example.util.quietly
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The PSK Reporter sender against a local UDP socket (never the real service). */
@RunWith(RobolectricTestRunner::class)
class PskReporterClientSocketTest {
    private lateinit var server: DatagramSocket
    private lateinit var client: PskReporterClient

    @Before fun setUp() {
        server = DatagramSocket(0, InetAddress.getLoopbackAddress()).apply { soTimeout = 5_000 }
        client = PskReporterClient("JS8-Tactical test", "127.0.0.1", server.localPort)
    }

    @After fun tearDown() {
        quietly { client.stop(flush = false) }
        server.close()
    }

    private fun receive(timeoutMs: Int = 5_000): ByteArray? {
        server.soTimeout = timeoutMs
        val buf = ByteArray(16_384)
        val p = DatagramPacket(buf, buf.size)
        return try {
            server.receive(p)
            buf.copyOf(p.length)
        } catch (_: SocketTimeoutException) {
            null
        }
    }

    private fun u16(b: ByteArray, at: Int) = ((b[at].toInt() and 0xff) shl 8) or (b[at + 1].toInt() and 0xff)
    private fun ascii(b: ByteArray) = String(b, Charsets.ISO_8859_1)

    @Test fun spotsGoOutWhenTheReceiverStops() {
        client.start()
        client.setLocalStation(" n0call ", "fn42", "Dipole")
        client.addSpot("KN4XYZ", "EM73", -12, 7_079_500L, "JS8", System.currentTimeMillis() / 1000)
        client.addSpot("W1AW", "FN31", 3, 14_079_000L, "JS8", System.currentTimeMillis() / 1000)
        client.stop(flush = true)
        val p = receive()!!
        assertEquals(PskReporterPacket.IPFIX_VERSION, u16(p, 0))
        assertEquals("length field", p.size, u16(p, 2))
        val text = ascii(p)
        assertTrue("N0CALL" in text && "FN42" in text && "Dipole" in text && "JS8-Tactical test" in text)
        assertTrue("KN4XYZ" in text && "W1AW" in text && "FN31" in text)
    }

    @Test fun aFlushWithNothingHeardStillAnnouncesTheReceiver() {
        client.start()
        client.setLocalStation("N0CALL", "FN31", "")
        client.stop(flush = true)
        val p = receive()!!
        assertTrue("N0CALL" in ascii(p))
    }

    @Test fun withoutACallsignOrGridNothingIsSent() {
        client.start()
        client.setLocalStation("", "FN31", "")
        client.addSpot("KN4XYZ", "EM73", -12, 7_079_500L, "JS8", System.currentTimeMillis() / 1000)
        client.stop(flush = true)
        assertEquals(null, receive(1_000))
    }

    @Test fun spotsBeforeStartAndDiscardedSpotsAreDropped() {
        client.addSpot("EARLY", "EM73", -12, 7_079_500L, "JS8", 0)
        client.start()
        client.setLocalStation("N0CALL", "FN31", "")
        client.addSpot("KN4XYZ", "EM73", -12, 7_079_500L, "JS8", System.currentTimeMillis() / 1000)
        client.stop(flush = true, discardPending = true)
        val p = ascii(receive()!!)
        assertTrue("EARLY" !in p && "KN4XYZ" !in p)
    }

    @Test fun manySpotsAreSplitAcrossPackets() {
        client.start()
        client.setLocalStation("N0CALL", "FN31", "")
        val now = System.currentTimeMillis() / 1000
        repeat(400) { client.addSpot("K${it}ABC", "EM73", -10, 7_079_000L + it * 10, "JS8", now) }
        client.stop(flush = true)
        val seen = mutableSetOf<String>()
        var packets = 0
        while (true) {
            val p = receive(2_000) ?: break
            packets++
            assertTrue(p.size <= PskReporterPacket.MAX_PAYLOAD_LENGTH)
            Regex("K\\d+ABC").findAll(ascii(p)).forEach { seen += it.value }
        }
        assertTrue("$packets packets", packets > 1)
        assertEquals(400, seen.size)
    }

    @Test fun stoppingTwiceOrWithoutStartingIsHarmless() {
        client.stop(flush = true)
        client.start()
        client.start()
        client.stop(flush = false)
        client.stop(flush = false)
        assertEquals(null, receive(500))
    }
}
