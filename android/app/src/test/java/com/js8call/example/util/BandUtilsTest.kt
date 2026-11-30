package com.js8call.example.util

import org.junit.Assert.assertEquals
import org.junit.Test

class BandUtilsTest {
    @Test fun amateurBandsByName() {
        val cases = mapOf(
            1_842_000L to "160m", 3_578_000L to "80m", 5_357_000L to "60m", 7_078_000L to "40m", 10_130_000L to "30m",
            14_078_000L to "20m", 18_104_000L to "17m", 21_078_000L to "15m", 24_922_000L to "12m", 28_078_000L to "10m",
            50_318_000L to "6m", 144_178_000L to "2m", 432_100_000L to "70cm",
        )
        cases.forEach { (hz, band) -> assertEquals("$hz", band, BandUtils.bandLabelForFrequencyHz(hz)) }
    }

    @Test fun anyOtherFrequencyByItsMegahertz() {
        assertEquals("11mhz", BandUtils.bandLabelForFrequencyHz(11_175_000L))
        assertEquals("11.2MHz", BandUtils.bandLabelForFrequencyHz(11_175_000L, BandUtils.FallbackStyle.ONE_DECIMAL_MHZ))
    }
}
