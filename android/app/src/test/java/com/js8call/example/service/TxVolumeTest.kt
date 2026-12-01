package com.js8call.example.service

import com.js8call.example.service.TxVolume.Level
import com.js8call.example.service.TxVolume.Reading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TxVolumeTest {
    @Test
    fun zeroIsMuted() {
        assertEquals(Level.MUTED, TxVolume.level(0, 15, fixed = false))
    }

    @Test
    fun theLowestFifthIsLow() {
        assertEquals(Level.LOW, TxVolume.level(1, 15, fixed = false))
        assertEquals(Level.LOW, TxVolume.level(3, 15, fixed = false))
        assertEquals(Level.OK, TxVolume.level(4, 15, fixed = false))
        assertEquals(Level.OK, TxVolume.level(15, 15, fixed = false))
    }

    @Test
    fun aFixedVolumeIsNeverFlagged() {
        assertEquals(Level.FIXED, TxVolume.level(0, 15, fixed = true))
        assertFalse(TxVolume.remind(Reading(0, 15, fixed = true), enabled = true))
    }

    @Test
    fun anUnknownRangeIsLeftAlone() {
        assertEquals(Level.OK, TxVolume.level(0, 0, fixed = false))
    }

    @Test
    fun remindsOnlyWhenMutedOrLowAndTurnedOn() {
        assertTrue(TxVolume.remind(Reading(0, 15, fixed = false), enabled = true))
        assertTrue(TxVolume.remind(Reading(2, 15, fixed = false), enabled = true))
        assertFalse(TxVolume.remind(Reading(2, 15, fixed = false), enabled = false))
        assertFalse(TxVolume.remind(Reading(10, 15, fixed = false), enabled = true))
        assertFalse(TxVolume.remind(null, enabled = true))
    }

    @Test
    fun theLogLineSaysWhatTheRadioGets() {
        assertEquals(
            "TX audio: media volume 0/15 on USB Headset (ID: 7) (muted: the radio gets no audio)",
            TxVolume.logLine(Reading(0, 15, fixed = false), "USB Headset (ID: 7)")
        )
        assertEquals(
            "TX audio: media volume 2/15 on USB Headset (ID: 7) (low: the radio may get too little audio)",
            TxVolume.logLine(Reading(2, 15, fixed = false), "USB Headset (ID: 7)")
        )
        assertEquals(
            "TX audio: media volume 12/15 on the default output",
            TxVolume.logLine(Reading(12, 15, fixed = false), "the default output")
        )
        assertEquals(
            "TX audio: media volume fixed by the device on USB Headset (ID: 7)",
            TxVolume.logLine(Reading(5, 15, fixed = true), "USB Headset (ID: 7)")
        )
        assertEquals("TX audio: media volume unknown on the default output", TxVolume.logLine(null, "the default output"))
    }
}
