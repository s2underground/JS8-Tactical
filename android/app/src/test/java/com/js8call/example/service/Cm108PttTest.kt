package com.js8call.example.service

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Cm108PttTest {
    /** Records the reports; fails them while [working] is false. */
    private class FakeHid : HidOutput {
        val reports = mutableListOf<List<Int>>()
        var working = true
        var closed = false

        override fun setOutputReport(report: ByteArray): Boolean {
            if (!working) return false
            reports += report.map { it.toInt() and 0xff }
            return true
        }

        override fun close() {
            closed = true
        }
    }

    // --- The report, as Hamlib and Dire Wolf write it to hidraw: [0, levels, directions, 0]

    @Test
    fun gpio3KeyedAndUnkeyed() {
        assertArrayEquals(byteArrayOf(0, 0x04, 0x04, 0), Cm108.report(3, keyed = true))
        assertArrayEquals(byteArrayOf(0, 0x00, 0x04, 0), Cm108.report(3, keyed = false))
    }

    @Test
    fun everyPinHasItsOwnBit() {
        for (gpio in 1..8) {
            val bit = 1 shl (gpio - 1)
            val on = Cm108.report(gpio, true).map { it.toInt() and 0xff }
            assertEquals(listOf(0, bit, bit, 0), on)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun pinZeroIsRefused() {
        Cm108.report(0, true)
    }

    @Test(expected = IllegalArgumentException::class)
    fun pinNineIsRefused() {
        Cm108.report(9, true)
    }

    @Test
    fun pinSettingFallsBackToGpio3() {
        assertEquals(3, Cm108.gpioFrom(null))
        assertEquals(3, Cm108.gpioFrom(""))
        assertEquals(3, Cm108.gpioFrom("9"))
        assertEquals(3, Cm108.gpioFrom("x"))
        assertEquals(4, Cm108.gpioFrom(" 4 "))
    }

    // --- Which cards

    @Test
    fun knownChips() {
        assertTrue(Cm108.isKnownChip(0x0d8c, 0x0012)) // CM108B
        assertTrue(Cm108.isKnownChip(0x0d8c, 0x013a)) // CM119A
        assertTrue(Cm108.isKnownChip(0x0d8c, 0x000c)) // CM108
        assertTrue(Cm108.isKnownChip(0x0c76, 0x1607)) // SSS1623
        assertTrue(Cm108.isKnownChip(0x1209, 0x7388)) // AIOC
        assertFalse(Cm108.isKnownChip(0x0d8c, 0x0014))
        assertFalse(Cm108.isKnownChip(0x1209, 0x0001))
        assertFalse(Cm108.isKnownChip(0x10c4, 0xea60)) // a CP2102 serial chip
    }

    private val headset = Cm108.Candidate(0x046d, 0x0a44, "Headset", deviceId = 1)
    private val digirig = Cm108.Candidate(0x0d8c, 0x0012, "USB Audio Device", deviceId = 2)

    @Test
    fun automaticTakesTheFirstKnownChip() {
        assertEquals(digirig, Cm108.pick(listOf(headset, digirig), "auto"))
        assertEquals(digirig, Cm108.pick(listOf(headset, digirig), null))
        assertNull(Cm108.pick(listOf(headset), "auto"))
    }

    @Test
    fun aSavedCardIsFoundByItsIds() {
        assertEquals("0d8c:0012", digirig.key)
        assertEquals(headset, Cm108.pick(listOf(headset, digirig), "046D:0A44"))
        assertNull(Cm108.pick(listOf(headset), "0d8c:0012"))
    }

    @Test
    fun anUnknownChipSaysSo() {
        assertTrue(headset.label.contains("not known"))
        assertFalse(digirig.label.contains("not known"))
    }

    // --- Keying

    @Test
    fun keysAndUnkeysThePin() {
        val hid = FakeHid()
        val ptt = Cm108Ptt(hid, 3)
        assertTrue(ptt.setPtt(true))
        assertTrue(ptt.keyed)
        assertTrue(ptt.setPtt(false))
        assertFalse(ptt.keyed)
        assertEquals(listOf(listOf(0, 4, 4, 0), listOf(0, 0, 4, 0)), hid.reports)
    }

    @Test
    fun aFailedReportIsReportedAndLeavesTheStateAlone() {
        val hid = FakeHid()
        val ptt = Cm108Ptt(hid, 3)
        assertTrue(ptt.setPtt(true))
        hid.working = false
        assertFalse(ptt.setPtt(false))
        // Still keyed as far as we know: the release has to be tried again.
        assertTrue(ptt.keyed)
    }

    @Test
    fun closeUnkeysFirst() {
        val hid = FakeHid()
        val ptt = Cm108Ptt(hid, 5)
        ptt.setPtt(true)
        ptt.close()
        assertEquals(listOf(0, 0, 0x10, 0), hid.reports.last())
        assertTrue(hid.closed)
        assertFalse(ptt.keyed)
    }

    @Test
    fun aThrowingLinkCountsAsAFailure() {
        val ptt = Cm108Ptt(
            object : HidOutput {
                override fun setOutputReport(report: ByteArray): Boolean = throw IllegalStateException("unplugged")
                override fun close() = Unit
            },
            3
        )
        assertFalse(ptt.setPtt(true))
        assertFalse(ptt.keyed)
    }
}
