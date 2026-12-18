package com.js8call.example.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CustomFrequenciesTest {
    @Test fun roundTripKeepsOrderAndNames() {
        val list = listOf(
            CustomFrequencies.Entry(7_107_000, "GhostNet"),
            CustomFrequencies.Entry(7_095_000, "Local Net"),
            CustomFrequencies.Entry(14_078_500, "")
        )
        assertEquals(list, CustomFrequencies.parse(CustomFrequencies.encode(list)))
    }

    @Test fun labelsReadLikeThePresets() {
        // Presets read "40m - 7.078 MHz"; RadioControls.shortLabel turns " - " into " · ".
        assertEquals("GhostNet - 7.107 MHz", CustomFrequencies.bandLabel(CustomFrequencies.Entry(7_107_000, "GhostNet")))
        assertEquals("Custom - 14.0785 MHz", CustomFrequencies.bandLabel(CustomFrequencies.Entry(14_078_500, " ")))
        assertEquals("GhostNet · 7.107", RadioControls.shortLabel("GhostNet - 7.107 MHz"))
    }

    @Test fun anyPositiveFrequencyIsAccepted() {
        assertEquals(7_095_000L, CustomFrequencies.parseMhz("7.095"))
        assertEquals(7_095_000L, CustomFrequencies.parseMhz(" 7,095 "))
        assertEquals(146_520_000L, CustomFrequencies.parseMhz("146.52"))
        assertNull(CustomFrequencies.parseMhz("0"))
        assertNull(CustomFrequencies.parseMhz("abc"))
        assertNull(CustomFrequencies.parseMhz("NaN"))
    }

    @Test fun kHzTypedInTheMhzBoxIsCaught() {
        // Issue #124: "7110" was saved as 7,110 MHz and the radio never moved
        assertEquals(CustomFrequencies.Typed.LooksLikeKhz(7_110_000, null), CustomFrequencies.readTyped("7110"))
        assertNull(CustomFrequencies.parseMhz("7110"))
        // Hz, and kHz with a fraction
        assertEquals(CustomFrequencies.Typed.LooksLikeKhz(7_110_000, null), CustomFrequencies.readTyped("7110000"))
        assertEquals(CustomFrequencies.Typed.LooksLikeKhz(14_078_500, null), CustomFrequencies.readTyped("14078.5"))
        assertEquals(CustomFrequencies.Typed.LooksLikeKhz(144_174_000, null), CustomFrequencies.readTyped("144174"))
        // 160 m in kHz is also a figure the app could tune as MHz (23 cm range): offered both ways
        assertEquals(CustomFrequencies.Typed.LooksLikeKhz(1_842_000, 1_842_000_000), CustomFrequencies.readTyped("1842"))
    }

    @Test fun aFlaggedFigureTypedAgainIsKeptAsMhz() {
        assertEquals(CustomFrequencies.Typed.Ok(1_296_500_000), CustomFrequencies.readTyped("1296.5", confirmedAsMhz = true))
        // Past anything the app tunes, typing it again doesn't make it a frequency
        assertEquals(CustomFrequencies.Typed.LooksLikeKhz(7_110_000, null), CustomFrequencies.readTyped("7110", confirmedAsMhz = true))
    }

    @Test fun ordinaryMhzFiguresAreNotQuestioned() {
        assertEquals(CustomFrequencies.Typed.Ok(3_575_000), CustomFrequencies.readTyped("3.575"))
        assertEquals(CustomFrequencies.Typed.Ok(432_100_000), CustomFrequencies.readTyped("432.1"))
        assertEquals(CustomFrequencies.Typed.Ok(999_999_000), CustomFrequencies.readTyped("999.999"))
        assertEquals(CustomFrequencies.Typed.Bad, CustomFrequencies.readTyped("-7.1"))
        assertEquals(CustomFrequencies.Typed.Bad, CustomFrequencies.readTyped("Infinity"))
        assertEquals(CustomFrequencies.Typed.Bad, CustomFrequencies.readTyped(""))
    }

    @Test fun junkLinesAndDuplicatesAreDropped() {
        val raw = "7107000\tGhostNet\nnot a number\tx\n-5\tneg\n7107000\tagain\n3575000"
        assertEquals(
            listOf(CustomFrequencies.Entry(7_107_000, "GhostNet"), CustomFrequencies.Entry(3_575_000, "")),
            CustomFrequencies.parse(raw)
        )
    }

    @Test fun labelsAreOneShortLine() {
        assertEquals("Net A", CustomFrequencies.cleanLabel("  Net\t\nA "))
        assertEquals(CustomFrequencies.MAX_LABEL, CustomFrequencies.cleanLabel("x".repeat(100)).length)
    }
}
