package com.js8call.example.network

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decodes the packets PskReporterPacket builds, field by field, against the IPFIX layout. */
class PskReporterPacketTest {
    private val station = PskReporterPacket.Station("N0CALL", "FN31", "JS8-Tactical test", "dipole")
    private val spot = PskReporterPacket.Spot("K1ABC", "FN42", -12, 14_079_250, "JS8", 1_764_000_000)

    private class Reader(bytes: ByteArray) {
        val b: ByteBuffer = ByteBuffer.wrap(bytes)
        fun u8() = b.get().toInt() and 0xFF
        fun u16() = b.short.toInt() and 0xFFFF
        fun i32() = b.int
        fun str(): String {
            val n = u8()
            val a = ByteArray(n)
            b.get(a)
            return String(a, Charsets.UTF_8)
        }
        fun freq(): Long {
            var f = 0L
            repeat(5) { f = (f shl 8) or u8().toLong() }
            return f
        }
    }

    /** Set id → record bytes, in order. */
    private fun sets(packet: ByteArray): List<Pair<Int, ByteArray>> {
        val r = Reader(packet)
        assertEquals(PskReporterPacket.IPFIX_VERSION, r.u16())
        assertEquals(packet.size, r.u16())
        r.i32()
        r.i32()
        r.i32()
        val out = ArrayList<Pair<Int, ByteArray>>()
        while (r.b.remaining() >= 4) {
            val id = r.u16()
            val len = r.u16()
            assertTrue("set length $len", len >= 4 && len % 4 == 0 && len - 4 <= r.b.remaining())
            val body = ByteArray(len - 4)
            r.b.get(body)
            out += id to body
        }
        assertEquals(0, r.b.remaining())
        return out
    }

    @Test fun headerFields() {
        val p = PskReporterPacket.newMessage(0x01020304, false, station).finish(sequence = 77, exportTimeSeconds = 1_764_000_123)
        assertEquals(0, p.size % 4)
        val r = Reader(p)
        r.u16()
        r.u16()
        assertEquals(1_764_000_123, r.i32())
        assertEquals(77, r.i32())
        assertEquals(0x01020304, r.i32())
    }

    @Test fun descriptorsReceiverAndSpots() {
        val m = PskReporterPacket.newMessage(1, true, station)
        assertTrue(m.includesDescriptors)
        assertTrue(m.tryAdd(spot))
        assertTrue(m.tryAdd(spot.copy(call = "W1AW", snr = 5, frequencyHz = 7_078_000)))
        val s = sets(m.finish(0, 0))
        assertEquals(listOf(2, 3, PskReporterPacket.TEMPLATE_ID_RECEIVER, PskReporterPacket.TEMPLATE_ID_SENDER), s.map { it.first })

        val sender = Reader(s[0].second)
        assertEquals(PskReporterPacket.TEMPLATE_ID_SENDER, sender.u16())
        assertEquals(7, sender.u16()) // fields in a spot record

        val rx = Reader(s[2].second)
        assertEquals(listOf("N0CALL", "FN31", "JS8-Tactical test", "dipole"), List(4) { rx.str() })

        val tx = Reader(s[3].second)
        for ((call, snr, f) in listOf(Triple("K1ABC", -12, 14_079_250L), Triple("W1AW", 5, 7_078_000L))) {
            assertEquals(call, tx.str())
            assertEquals(f, tx.freq())
            assertEquals(snr, tx.b.get().toInt())
            assertEquals("JS8", tx.str())
            assertEquals("FN42", tx.str())
            assertEquals(PskReporterPacket.REPORTER_SOURCE_AUTOMATIC, tx.u8())
            assertEquals(1_764_000_000, tx.i32())
        }
    }

    @Test fun noSpotsMeansNoSpotSet() {
        val s = sets(PskReporterPacket.newMessage(1, false, station).finish(0, 0))
        assertEquals(listOf(PskReporterPacket.TEMPLATE_ID_RECEIVER), s.map { it.first })
    }

    @Test fun messageStopsAtTheSizeLimit() {
        val m = PskReporterPacket.newMessage(1, true, station)
        val big = spot.copy(call = "X".repeat(300), grid = "Y".repeat(300))
        var added = 0
        while (m.tryAdd(big)) added++
        assertTrue(added > 0)
        assertEquals(added, m.spotCount)
        val p = m.finish(0, 0)
        assertTrue(p.size <= PskReporterPacket.MAX_PAYLOAD_LENGTH)
        assertEquals(p.size, sets(p).sumOf { it.second.size + 4 } + 16)
    }

    @Test fun finishedMessageIsSealed() {
        val m = PskReporterPacket.newMessage(1, false, station)
        m.finish(0, 0)
        assertTrue(runCatching { m.tryAdd(spot) }.isFailure)
        assertTrue(runCatching { m.finish(0, 0) }.isFailure)
    }

    @Test fun stringsAreCutAtACharacterBoundary() {
        assertEquals(254, PskReporterPacket.encodeString("A".repeat(300)).size)
        val accented = PskReporterPacket.encodeString("é".repeat(200)) // 2 bytes each
        assertEquals(254, accented.size)
        assertEquals("é".repeat(127), String(accented, Charsets.UTF_8))
        val emoji = PskReporterPacket.encodeString("📡".repeat(100)) // 4 bytes each
        assertEquals(252, emoji.size)
        assertFalse(String(emoji, Charsets.UTF_8).contains('�'))
    }

    @Test fun bands() {
        assertEquals("20m", PskReporterPacket.bandKey(14_078_000))
        assertEquals("40m", PskReporterPacket.bandKey(7_078_000))
        assertEquals("2m", PskReporterPacket.bandKey(144_178_000))
        assertEquals("14.4MHz", PskReporterPacket.bandKey(14_400_000))
    }
}
