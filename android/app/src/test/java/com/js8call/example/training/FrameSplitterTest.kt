package com.js8call.example.training

import com.js8call.example.service.MsgAssembler
import com.js8call.example.service.RelayProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Scenario transmissions become the frames a receiver would decode. */
class FrameSplitterTest {
    private fun tx(
        text: String,
        to: String? = "@RIDGE",
        raw: Boolean = false,
        via: List<String> = emptyList(),
        relay: Boolean = via.isNotEmpty()
    ) = Scenario.Event.Transmission(0, "Q1ABC", to, text, raw, via, relay, 1500f, -10, Scenario.Speed.NORMAL, emptySet())

    @Test fun aShortCommandFitsTheDirectedFrame() {
        assertEquals(listOf(FrameSplitter.Frame("Q1ABC: Q2ABC SNR -12", 3)), FrameSplitter.split(tx("snr -12", to = "Q2ABC")))
        assertEquals(listOf(FrameSplitter.Frame("Q1ABC: Q2ABC SNR?", 3)), FrameSplitter.split(tx("SNR?", to = "Q2ABC")))
        assertEquals(listOf(FrameSplitter.Frame("Q1ABC: Q2ABC ACK", 3)), FrameSplitter.split(tx("ACK", to = "Q2ABC")))
    }

    @Test fun aRawFrameIsSentAsWritten() {
        assertEquals(
            listOf(FrameSplitter.Frame("Q1ABC: @HB HEARTBEAT EM29", 3)),
            FrameSplitter.split(tx("Q1ABC: @HB HEARTBEAT EM29", raw = true))
        )
    }

    @Test fun freeTextIsAHeaderThenFlaggedDataFrames() {
        val frames = FrameSplitter.split(tx("ROAD BLOCKED AT THE BRIDGE ON COUNTY 12, REROUTING NORTH"))
        assertEquals(FrameSplitter.Frame("Q1ABC: @RIDGE ", FrameSplitter.FIRST), frames.first())
        assertTrue(frames.size > 2)
        frames.drop(1).dropLast(1).forEach { assertEquals(FrameSplitter.DATA, it.type) }
        assertEquals(FrameSplitter.DATA or FrameSplitter.LAST, frames.last().type)
        assertEquals("ROAD BLOCKED AT THE BRIDGE ON COUNTY 12, REROUTING NORTH", frames.drop(1).joinToString("") { it.text })
    }

    @Test fun framesCarryNoMoreThanJs8HuffmanFits() {
        // E is 3 bits: 23 of them (69 bits) fit one frame, the 24th starts the next.
        assertEquals(listOf("E".repeat(23), "E"), FrameSplitter.chunks("E".repeat(24)))
        // 8-bit digits: 8 fit (64 bits), not 9 (72).
        assertEquals(listOf("44444444", "4"), FrameSplitter.chunks("444444444"))
    }

    @Test fun aStoredMessageCarriesTheChecksumJs8CallAdds() {
        val frames = FrameSplitter.split(tx("MSG WARMING CENTER OPEN AT FIRE HALL"))
        assertEquals("Q1ABC: @RIDGE MSG ", frames.first().text)
        val (text, intact) = MsgAssembler.clean(frames.drop(1).joinToString("") { it.text })
        assertEquals("WARMING CENTER OPEN AT FIRE HALL", text)
        assertTrue(intact)
    }

    @Test fun aRelayNamesEachHopAndIsChecksummed() {
        val frames = FrameSplitter.split(tx("GREEN HERE", to = "@RIDGE", via = listOf("Q2ABC")))
        assertEquals("Q1ABC: Q2ABC> ", frames.first().text)
        val cmd = RelayProtocol.parseDirectedCommand(frames.joinToString("") { it.text })!!
        assertEquals("Q2ABC", cmd.to)
        assertEquals(">", cmd.command)
        val (valid, body) = RelayProtocol.validateChecksum(cmd.payload)
        assertTrue(valid)
        assertEquals("@RIDGE>GREEN HERE", body)
    }

    @Test fun aOneHopRelayGoesToItsTarget() {
        val frames = FrameSplitter.split(tx("GREEN *DE* Q4QRP", to = "@RIDGE", relay = true))
        assertEquals("Q1ABC: @RIDGE> ", frames.first().text)
    }
}
