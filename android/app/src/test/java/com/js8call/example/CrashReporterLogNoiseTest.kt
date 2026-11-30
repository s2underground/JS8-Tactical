package com.js8call.example

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a report's app log keeps of Hamlib's trace: enough to see what the radio was told. */
class CrashReporterLogNoiseTest {
    private fun dropped(line: String) = CrashReporter.LOG_NOISE.containsMatchIn(line)

    @Test fun keepsCommandsThatChangeTheRadio() {
        // Synthetic lines in logcat's layout (dated 01-01).
        val kept = listOf(
            "01-01 00:00:01.000 D/HamlibDebug( 1000): icom_transaction: cmd=0x25, subcmd=0x00, payload_len=5",
            "01-01 00:00:01.000 D/HamlibDebug( 1000): icom_transaction: cmd=0x26, subcmd=0x00, payload_len=3",
            "01-01 00:00:01.000 D/HamlibDebug( 1000): icom_transaction: cmd=0x1c, subcmd=0x00, payload_len=1",
            "01-01 00:00:01.000 V/HamlibDebug( 1000): icom_set_freq called currVFO=7078000",
            "01-01 00:00:01.000 D/HamlibDebug( 1000): icom_set_mode_x26: vfo=currVFO, vfo_number=0",
            "01-01 00:00:01.000 D/HamlibDebug( 1000): ****4:frame.c(330):icom_one_transaction returning(-9) Command rejected",
            "01-01 00:00:01.000 W/HamlibDebug( 1000): icom_rig_open: Unable to determine Icom echo status"
        )
        kept.forEach { assertFalse(it, dropped(it)) }
    }

    @Test fun dropsThePollingChatter() {
        val gone = listOf(
            // Reading the frequency every 2 s: no payload.
            "01-01 00:00:01.000 D/HamlibDebug( 1000): icom_transaction: cmd=0x25, subcmd=0x00, payload_len=0",
            "01-01 00:00:01.000 D/HamlibDebug( 1000): ***3:frame.c(525):icom_transaction entered",
            "01-01 00:00:01.000 D/HamlibDebug( 1000): read_string_generic called, rxmax=200 direct=1, expected_len=1",
            "01-01 00:00:01.000 D/HamlibDebug( 1000): ****4:frame.c(403):icom_one_transaction returning(0)"
        )
        gone.forEach { assertTrue(it, dropped(it)) }
    }
}
