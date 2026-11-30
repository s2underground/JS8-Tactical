package com.js8call.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsPrivacyTest {
    private fun scrub(s: String) = DiagnosticsPrivacy.scrub(s, "KQ4BR")

    @Test fun ownCallAnyCaseOrSuffix() {
        val out = scrub("KQ4BR: @HB HEARTBEAT EM96\nkq4br/p sent; grid em96ab; VE3/KQ4BR")
        assertFalse(out.contains("KQ4BR", ignoreCase = true))
        assertEquals("MY-STATION: @HB HEARTBEAT EM96\nMY-STATION sent; grid em96**; MY-STATION", out)
    }

    @Test fun otherCallsGetStableLabels() {
        val out = scrub("K9DGY: W9ZOM SNR -10\nW9ZOM: K9DGY ACK\nK9DGY/M heard FN31")
        assertEquals("STATION-1: STATION-2 SNR -10\nSTATION-2: STATION-1 ACK\nSTATION-1 heard FN31", out)
    }

    @Test fun groupsVersionsAndRadioNamesStay() {
        val s = "@GHOSTNET MSG · JS8-Tactical 1.2.0-alpha.3 · JS8CALL · Xiegu X6100 · G90 · Android 14 · SM-X306B · 7.107 MHz"
        assertEquals(s, scrub(s))
    }

    @Test fun addressesMasked() {
        val out = scrub("bt addr=00:1A:7D:DA:71:13 rigctld 192.168.1.40:4532 mail joe@example.com, report to js8tactical@proton.me, local 127.0.0.1")
        assertTrue(out.contains("XX:XX:XX:XX:XX:13"))
        assertFalse(out.contains("00:1A:7D"))
        assertTrue(out.contains("[IP]:4532"))
        assertTrue(out.contains("[EMAIL]"))
        assertTrue(out.contains("js8tactical@proton.me"))
        assertTrue(out.contains("127.0.0.1"))
        assertEquals("build E031.47.18.42", scrub("build E031.47.18.42"))
    }

    // Found by the Kotlin fuzzer: a "/" right before a callsign used to protect it from the scrub.
    @Test fun callsAfterSlashMasked() {
        val out = scrub("via VE3/K9DGY, path 8.21./kq4br[6")
        assertFalse(out.contains("K9DGY"))
        assertFalse(out.contains("KQ4BR", ignoreCase = true))
        assertEquals("via VE3/STATION-1, path 8.21./MY-STATION[6", out)
    }

    // Audit (Nov 25): GPS fills the grid to 8 characters, and reports carry MGRS and coordinates.
    // Grids keep the 4 characters JS8 transmits; the finer ones are starred.
    @Test fun gridsCutToFourCharacters() {
        assertEquals("grid em96**** and FN31****, square EM73", scrub("grid em96ab12 and FN31pr45, square EM73"))
    }

    // Build 360: the Digirig's USB id 10c4:ea60 came out as 10c4:[GRID].
    @Test fun usbIdsStay() {
        assertEquals("usb 10c4:ea60 and 0bda:2838", scrub("usb 10c4:ea60 and 0bda:2838"))
    }

    @Test fun mgrsMaskedHoweverWritten() {
        val out = scrub("#SPOT 17S MV 12345 67890 1500Z; #POS 17SMV1234567890; at 4QFJ 1234 5678; area 1C AA 0 0")
        assertFalse(out.contains("12345"))
        assertFalse(out.contains("1234567890"))
        assertFalse(out.contains("4QFJ"))
        assertEquals("#SPOT [MGRS] 1500Z; #POS [MGRS]; at [MGRS]; area [MGRS]", out)
    }

    @Test fun coordinatesMasked() {
        val out = scrub("fix 35.12345, -84.56789 acc 5m; lat=35.1234 lon: -84.5678; Latitude 35.9")
        assertEquals("fix [LATLON] acc 5m; lat=[COORD] lon: [COORD]; Latitude [COORD]", out)
    }

    @Test fun ordinaryNumbersStay() {
        val s = "dial 7.078 MHz, offset 1500 Hz, dt 0.12, build 1.2.0-alpha.5, SM-X356B, Android 14, 300 Hz hum"
        assertEquals(s, scrub(s))
    }

    // Second audit (N8): free message text can't be scrubbed by pattern, so only its length stays.
    @Test fun messageTextBecomesItsLength() {
        val log = "D/JS8EngineService: Decoded: MEET JOHN AT THE BRIDGE (SNR: -12 dB)\n" +
            "I/JS8Engine_Native: DECODED: SNR=-12 dB, freq=1500.0 Hz, text='HELLO MARY', raw='ABC123', type=1\n" +
            "I/JS8EngineService: TX request: text='MEET ME', directed='', submode=0\n" +
            "I/JS8EngineService: Auto HB ACK: 'W1ABC HEARTBEAT SNR -10'"
        val out = DiagnosticsPrivacy.redactMessageText(log)
        for (word in listOf("JOHN", "BRIDGE", "MARY", "ABC123", "MEET ME", "HEARTBEAT SNR")) assertFalse(word, out.contains(word))
        assertTrue(out.contains("Decoded: [23 chars] (SNR: -12 dB)"))
        assertTrue(out.contains("text='[10 chars]', raw='[6 chars]', type=1"))
        assertTrue(out.contains("TX request: text='[7 chars]'"))
        // The whole scrub does it too.
        assertFalse(scrub(log).contains("JOHN"))
    }

    /** Lines as the native decoder logs them (from a real report): raw frames decode back to calls and text. */
    @Test fun decoderDebugLinesLoseFramesAndUnpackedText() {
        val log = """
            11-29 19:18:59.213 D/JS8FrameDebug( 1925): Trying data unpacker: frame='VkPp3nQw27aK', decoded.type=0x03
            11-29 19:18:59.213 D/JS8FrameDebug( 1925): unpack_compound: frame='VkPp3nQw27aK', type=0, parts.size=0
            11-29 19:39:19.193 D/JS8FrameDebug( 1925): unpack_fast_data returned: 'ALREADY GOT MODELS FOR '
            11-29 19:40:19.195 D/JS8FrameDebug( 1925): unpack_fast_data returned: 'VARIANTS TOO 4MK'
            11-29 20:28:39.160 D/JS8FrameDebug( 1925): Trying data unpacker: frame='KQ4BR+VQ0Oivm', decoded.type=0x03
            11-29 19:18:59.213 I/JS8Engine_Native( 1925): DECODED: SNR=-12 dB, freq=1657.5 Hz, text='K9DGY: KQ4BR SNR?', raw='VkPp3nQw27aK', type=3, mode=1
        """.trimIndent()
        val out = scrub(log)
        for (leak in listOf("VkPp3nQw27aK", "ALREADY GOT", "MODELS", "VARIANTS", "4MK", "VQ0Oivm", "K9DGY", "KQ4BR")) {
            assertFalse("$leak in:\n$out", out.contains(leak))
        }
        assertTrue(out, out.contains("frame='[12 chars]'"))
        assertTrue(out, out.contains("returned: '[23 chars]'"))
        assertTrue("the lines stay, for timing and flow", out.lines().size == 6 && out.contains("decoded.type=0x03"))
    }
}
