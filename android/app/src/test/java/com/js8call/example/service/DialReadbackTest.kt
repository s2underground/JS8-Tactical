package com.js8call.example.service

import org.junit.Assert.assertEquals
import org.junit.Test

class DialReadbackTest {
    @Test fun aDialWithinTheToleranceIsConfirmed() {
        assertEquals(DialReadback.Result.Confirmed(7_078_000), DialReadback.check(7_078_000, 7_078_000))
        // A radio that tunes in 10 Hz (or coarser) steps
        assertEquals(DialReadback.Result.Confirmed(14_078_490), DialReadback.check(14_078_500, 14_078_490))
        assertEquals(DialReadback.Result.Confirmed(7_079_000), DialReadback.check(7_078_000, 7_079_000))
    }

    @Test fun aRadioThatStayedPutIsElsewhere() {
        // Issue #124: 7,110 MHz asked for, the FT-891 stayed on 7.078 MHz
        assertEquals(DialReadback.Result.Elsewhere(7_078_000), DialReadback.check(7_110_000_000, 7_078_000))
        assertEquals(DialReadback.Result.Elsewhere(7_076_000), DialReadback.check(7_078_000, 7_076_000))
    }

    @Test fun noReadingTellsNothing() {
        assertEquals(DialReadback.Result.Unknown, DialReadback.check(7_078_000, null))
        assertEquals(DialReadback.Result.Unknown, DialReadback.check(7_078_000, 0))
        assertEquals(DialReadback.Result.Unknown, DialReadback.check(7_078_000, -1))
    }

    @Test fun frequenciesReadInMhz() {
        assertEquals("7.078", DialReadback.mhz(7_078_000))
        assertEquals("14.0785", DialReadback.mhz(14_078_500))
        assertEquals("7110", DialReadback.mhz(7_110_000_000))
    }
}
