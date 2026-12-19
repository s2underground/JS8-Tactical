package com.js8call.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsPrivacyTest {
    private fun scrub(s: String) = DiagnosticsPrivacy.scrub(s, "KX4ME")

    @Test fun ipv6Masked() {
        val out = scrub("rigctld at 2001:db8:85a3::8a2e:370:7334 port 4532 and fe80::1c2b:3cff:fe4d:5e6f%wlan0")
        assertFalse(out, out.contains("2001:db8") || out.contains("fe80"))
        assertEquals(2, Regex("\\[IP\\]").findAll(out).count())
    }

    @Test fun localTimesWithAZoneAreMasked() {
        assertEquals(
            "Heartbeat scheduled for [LOCAL TIME] (interval=10 min)",
            scrub("Heartbeat scheduled for Tue Dec 01 20:43:58 EST 2026 (interval=10 min)")
        )
        assertEquals("at [LOCAL TIME].", scrub("at Sat Jan 03 09:05:00 GMT+05:30 2026."))
        assertEquals("2026-12-02T01:43:58Z", scrub("2026-12-02T01:43:58Z"))
    }

    @Test fun aLabelNeverCompletesAnAddress() {
        assertEquals("STATION-[IP] and STATION-1", scrub("Q1ABC.1.1.1 and Q1ABC"))
    }

    // Found by the Kotlin fuzzer: a call glued between an address's digits isn't a whole word to
    // the call pass, but the address pass after it cut the digits in front away and left it standing.
    @Test fun aCallFreedByTheLastAddressPassIsMasked() {
        val out = scrub("Q2XYZ.1.1.11Q1ABC.1.1.1")
        assertFalse(out, Regex("(?<![A-Za-z0-9])Q1ABC(?![A-Za-z0-9])").containsMatchIn(out))
    }

    @Test fun clockTimesAndScopesAreNotAddresses() {
        val line = "01-01 12:34:56.789 I/JS8: js8::decode took 12:30 and ::1 stays"
        assertEquals(line, scrub(line))
    }

    @Test fun droppedAutomaticRepliesLoseTheirText() {
        for (line in listOf(
            "I/TransmitViewModel: Dropped stale automatic reply: text='W9NWS: K2ABC MEET AT THE CHURCH'",
            "I/TransmitViewModel: Auto-reply safeguard: dropped text='HELD MSG FROM N0XYZ'",
            "I/TransmitViewModel: Dropped a duplicate automatic reply: text='MY STATUS: SAFE AT HOME'"
        )) {
            val out = scrub(line)
            assertFalse(out, out.contains("CHURCH") || out.contains("HELD MSG") || out.contains("SAFE AT HOME"))
            assertTrue(out, out.contains("chars]"))
        }
    }

    @Test fun ownCallAnyCaseOrSuffix() {
        val out = scrub("KX4ME: @HB HEARTBEAT FN31\nkx4me/p sent; grid fn31pr; VE3/KX4ME")
        assertFalse(out.contains("KX4ME", ignoreCase = true))
        assertEquals("MY-STATION: @HB HEARTBEAT FN31\nMY-STATION sent; grid fn31**; MY-STATION", out)
    }

    @Test fun otherCallsGetStableLabels() {
        val out = scrub("W9NWS: K2ABC SNR -10\nK2ABC: W9NWS ACK\nW9NWS/M heard FN31")
        assertEquals("STATION-1: STATION-2 SNR -10\nSTATION-2: STATION-1 ACK\nSTATION-1 heard FN31", out)
    }

    @Test fun groupsVersionsAndRadioNamesStay() {
        val s = "@GHOSTNET MSG · JS8-Tactical 1.2.0-alpha.3 · JS8CALL · Xiegu X6100 · G90 · Android 14 · SM-X306B · 7.107 MHz"
        assertEquals(s, scrub(s))
    }

    @Test fun addressesMasked() {
        val out =
            scrub(
                "bt addr=00:1A:7D:DA:71:13 rigctld 192.168.1.40:4532 mail joe@example.com, report to js8tactical@proton.me, local 127.0.0.1"
            )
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
        val out = scrub("via VE3/W9NWS, path 8.21./kx4me[6")
        assertFalse(out.contains("W9NWS"))
        assertFalse(out.contains("KX4ME", ignoreCase = true))
        assertEquals("via VE3/STATION-1, path 8.21./MY-STATION[6", out)
    }

    // Audit (Nov 25): GPS fills the grid to 8 characters, and reports carry MGRS and coordinates.
    // Grids keep the 4 characters JS8 transmits; the finer ones are starred.
    @Test fun gridsCutToFourCharacters() {
        assertEquals("grid fn31**** and FN31****, square EM73", scrub("grid fn31ab12 and FN31pr45, square EM73"))
    }

    // Build 360: the Digirig's USB id 10c4:ea60 came out as 10c4:[GRID].
    @Test fun usbIdsStay() {
        assertEquals("usb 10c4:ea60 and 0bda:2838", scrub("usb 10c4:ea60 and 0bda:2838"))
    }

    @Test fun mgrsMaskedHoweverWritten() {
        val out = scrub("#SPOT 18S UJ 12345 67890 1500Z; #POS 18SUJ1234567890; at 4QFJ 1234 5678; area 1C AA 0 0")
        assertFalse(out.contains("12345"))
        assertFalse(out.contains("1234567890"))
        assertFalse(out.contains("4QFJ"))
        assertEquals("#SPOT [MGRS] 1500Z; #POS [MGRS]; at [MGRS]; area [MGRS]", out)
    }

    @Test fun coordinatesMasked() {
        val out = scrub("fix 51.47712, -0.00148 acc 5m; lat=51.4771 lon: -0.0015; Latitude 51.4")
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

    /** Lines laid out as the native decoder logs them: raw frames decode back to calls and text. */
    @Test fun decoderDebugLinesLoseFramesAndUnpackedText() {
        val log = """
            01-01 00:00:15.000 D/JS8FrameDebug( 1000): Trying data unpacker: frame='Ab3dEf5hIj7L', decoded.type=0x03
            01-01 00:00:15.000 D/JS8FrameDebug( 1000): unpack_compound: frame='Ab3dEf5hIj7L', type=0, parts.size=0
            01-01 00:00:30.000 D/JS8FrameDebug( 1000): unpack_fast_data returned: 'THE QUICK BROWN FOX JMP'
            01-01 00:00:45.000 D/JS8FrameDebug( 1000): unpack_fast_data returned: 'OVER THE LAZY 9DG'
            01-01 00:01:00.000 D/JS8FrameDebug( 1000): Trying data unpacker: frame='KX4ME+Zz9Yy8x', decoded.type=0x03
            01-01 00:00:15.000 I/JS8Engine_Native( 1000): DECODED: SNR=-12 dB, freq=1500.0 Hz, text='W9NWS: KX4ME SNR?', raw='Ab3dEf5hIj7L', type=3, mode=1
        """.trimIndent()
        val out = scrub(log)
        for (leak in listOf("Ab3dEf5hIj7L", "QUICK BROWN", "FOX", "LAZY", "9DG", "Zz9Yy8x", "W9NWS", "KX4ME")) {
            assertFalse("$leak in:\n$out", out.contains(leak))
        }
        assertTrue(out, out.contains("frame='[12 chars]'"))
        assertTrue(out, out.contains("returned: '[23 chars]'"))
        assertTrue("the lines stay, for timing and flow", out.lines().size == 6 && out.contains("decoded.type=0x03"))
    }

    @Test fun secretSettingValuesAreRedacted() {
        val key = "q3VfZ2xYb1N0ZXN0S2V5MTIzNDU2Nzg5MGFiY2RlZmc="
        val report = "dashboard_pin = 4821\ndashboard_pin_enabled = true\nscreenshot_mode_key = $key\nAPI_TOKEN: abc\nrelay_enabled = true"
        val out = scrub(report)
        assertFalse(out, "4821" in out || key in out || "abc" in out)
        assertTrue(out, "dashboard_pin = [REDACTED]" in out && "screenshot_mode_key = [REDACTED]" in out && "API_TOKEN: [REDACTED]" in out)
        assertTrue("names that only contain the word stay", "dashboard_pin_enabled = true" in out && "relay_enabled = true" in out)
        assertEquals("settles in one pass", out, scrub(out))
    }
}
