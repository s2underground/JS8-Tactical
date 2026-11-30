package com.js8call.example.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.js8call.example.network.PskReporterPacket
import java.nio.ByteBuffer

/**
 * PSK Reporter packets built from what the station hears: callsigns, grids and modes taken from
 * received text, in any characters and length.
 *
 * Checks: nothing throws; the packet is a well-formed IPFIX message (version, length field equal
 * to its size, 4-byte aligned, every set length consistent); it never passes the size limit; every
 * string is at most 254 bytes of valid UTF-8 and a prefix of what was given; spot fields read back
 * as written.
 */
object PskReporterPacketFuzz {
    @JvmStatic
    fun fuzzerTestOneInput(d: FuzzedDataProvider) {
        val station = PskReporterPacket.Station(d.consumeString(300), d.consumeString(20), "JS8-Tactical", d.consumeString(300))
        val m = PskReporterPacket.newMessage(d.consumeInt(), d.consumeBoolean(), station)
        val added = ArrayList<PskReporterPacket.Spot>()
        repeat(d.consumeInt(0, 120)) {
            val s = PskReporterPacket.Spot(
                d.consumeString(400),
                d.consumeString(20),
                d.consumeInt(-128, 127),
                d.consumeLong(0, 0xFF_FFFF_FFFFL),
                d.consumeString(10),
                d.consumeLong(0, Int.MAX_VALUE.toLong())
            )
            if (m.tryAdd(s)) added += s
            check(m.estimatedLength <= PskReporterPacket.MAX_PAYLOAD_LENGTH) { "estimate over the limit" }
        }
        val p = m.finish(d.consumeInt(), d.consumeInt())
        check(p.size <= PskReporterPacket.MAX_PAYLOAD_LENGTH) { "packet over the limit" }
        check(p.size % 4 == 0) { "not aligned" }

        val b = ByteBuffer.wrap(p)
        check(b.short.toInt() == PskReporterPacket.IPFIX_VERSION) { "version" }
        check((b.short.toInt() and 0xFFFF) == p.size) { "length field" }
        b.position(16)
        var sawSpots = false
        while (b.remaining() > 0) {
            val id = b.short.toInt() and 0xFFFF
            val len = b.short.toInt() and 0xFFFF
            check(len >= 4 && len % 4 == 0 && len - 4 <= b.remaining()) { "set length" }
            val end = b.position() + len - 4
            when (id) {
                PskReporterPacket.TEMPLATE_ID_RECEIVER -> {
                    for (want in listOf(station.call, station.grid, station.programId, station.antenna)) readString(b, want)
                }

                PskReporterPacket.TEMPLATE_ID_SENDER -> {
                    sawSpots = true
                    for (s in added) {
                        readString(b, s.call)
                        var f = 0L
                        repeat(5) { f = (f shl 8) or (b.get().toLong() and 0xFF) }
                        check(f == s.frequencyHz) { "frequency" }
                        check(b.get().toInt() == s.snr) { "snr" }
                        readString(b, s.mode)
                        readString(b, s.grid)
                        check(b.get().toInt() == PskReporterPacket.REPORTER_SOURCE_AUTOMATIC) { "source" }
                        check(b.int == s.timestampSeconds.toInt()) { "time" }
                    }
                    check(b.position() <= end && end - b.position() < 4) { "spot set padding" }
                }
            }
            b.position(end)
        }
        check(sawSpots == added.isNotEmpty()) { "spot set present iff spots were added" }
    }

    private fun readString(b: ByteBuffer, given: String) {
        val n = b.get().toInt() and 0xFF
        check(n <= PskReporterPacket.MAX_STRING_LENGTH) { "string too long" }
        val a = ByteArray(n)
        b.get(a)
        val full = given.toByteArray(Charsets.UTF_8)
        check(a.contentEquals(full.copyOf(n))) { "string is not a prefix of the input" }
        if (n < full.size) check((full[n].toInt() and 0xC0) != 0x80) { "cut inside a character" }
    }
}
