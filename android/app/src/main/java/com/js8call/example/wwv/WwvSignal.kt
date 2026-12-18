// SPDX-License-Identifier: MIT AND GPL-3.0-or-later
//
// Adapted from GPS UTC Clock + WWV Decoder (lib/wwv/wwv_signal.dart),
// https://github.com/doodlecomms/gps_utc_clock
// Copyright (c) 2026 Robert Russo. Used under the MIT License; the notice is kept in
// THIRD_PARTY_NOTICES.md. Ported to Kotlin for JS8-Tactical, with CHU added; changes are GPL-3.0.
package com.js8call.example.wwv

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What the HF time stations broadcast, and the geometry used to estimate how long the signal took
 * to arrive. WWV and WWVH from NIST Special Publication 250-67; CHU from the National Research
 * Council Canada's description of its broadcasts.
 *
 * WWV / WWVH: a 5 ms tick at the start of every second except :29 and :59, an 800 ms tone at second
 * :00 (1500 Hz at the top of the hour), and a 100 Hz BCD time code, one bit a second.
 *
 * CHU: a 300 ms pulse of 1000 Hz at the start of every second, 500 ms at second :00 (a full second
 * at the top of the hour, then 9 s of silence); second :29 is left out, seconds :31-:39 and :51-:59
 * have 10 ms ticks (an FSK time code and the voice announcement fill the rest). The leading edge
 * of each pulse is the second.
 */
object WwvSignal {
    /** The HF frequencies WWV transmits on (WWVH uses the first four), in Hz. */
    val WWV_FREQUENCIES_HZ = longArrayOf(2_500_000, 5_000_000, 10_000_000, 15_000_000, 20_000_000, 25_000_000)

    /** CHU's frequencies, in Hz (upper sideband with the carrier, so any receiver in USB or AM hears it). */
    val CHU_FREQUENCIES_HZ = longArrayOf(3_330_000, 7_850_000, 14_670_000)

    const val TICK_SECONDS = 0.005
    const val WWV_TICK_HZ = 1000.0
    const val WWVH_TICK_HZ = 1200.0
    const val CHU_TONE_HZ = 1000.0

    const val MINUTE_TONE_SECONDS = 0.8
    const val HOUR_TONE_HZ = 1500.0

    /** CHU's ordinary pulse, and its minute pulse. */
    const val CHU_PULSE_SECONDS = 0.3
    const val CHU_MINUTE_PULSE_SECONDS = 0.5

    /** 100 Hz subcarrier for WWV's BCD time code: high for 200 ms (0), 500 ms (1) or 800 ms (marker). */
    const val BCD_HZ = 100.0
    val NO_TICK_SECONDS = intArrayOf(29, 59)
    val MARKER_SECONDS = intArrayOf(9, 19, 29, 39, 49, 59)

    /** Where each bit of the WWV time code sits in the minute, with its weight. */
    val BCD_FIELDS: Map<String, List<Pair<Int, Int>>> = linkedMapOf(
        "yearUnits" to listOf(4 to 1, 5 to 2, 6 to 4, 7 to 8),
        "minutes" to listOf(10 to 1, 11 to 2, 12 to 4, 13 to 8, 15 to 10, 16 to 20, 17 to 40),
        "hours" to listOf(20 to 1, 21 to 2, 22 to 4, 23 to 8, 25 to 10, 26 to 20),
        "day" to listOf(30 to 1, 31 to 2, 32 to 4, 33 to 8, 35 to 10, 36 to 20, 37 to 40, 38 to 80, 40 to 100, 41 to 200),
        "yearTens" to listOf(51 to 10, 52 to 20, 53 to 40, 54 to 80)
    )

    private const val EARTH_KM = 6371.0
    private const val LAYER_KM = 300.0 // F2 layer height for the hop model
    private const val LIGHT_KM_PER_S = 299_792.458

    /** Centre of a 4- or 6-character Maidenhead square, or null if [grid] isn't one. */
    fun gridToLatLon(grid: String): Pair<Double, Double>? {
        val g = grid.trim().uppercase()
        if (g.length < 4) return null
        fun letter(i: Int, maxChar: Char) = g[i] in 'A'..maxChar
        fun digit(i: Int) = g[i] in '0'..'9'
        if (!letter(0, 'R') || !letter(1, 'R') || !digit(2) || !digit(3)) return null
        var lon = (g[0] - 'A') * 20.0 - 180 + (g[2] - '0') * 2
        var lat = (g[1] - 'A') * 10.0 - 90 + (g[3] - '0')
        if (g.length >= 6 && letter(4, 'X') && letter(5, 'X')) {
            lon += (g[4] - 'A') * (2.0 / 24) + 1.0 / 24
            lat += (g[5] - 'A') * (1.0 / 24) + 1.0 / 48
        } else {
            lon += 1
            lat += 0.5
        }
        return lat to lon
    }

    fun greatCircleKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        fun rad(d: Double) = d * PI / 180
        val dLat = rad(lat2 - lat1)
        val dLon = rad(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) + cos(rad(lat1)) * cos(rad(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_KM * asin(min(1.0, sqrt(a)))
    }

    /**
     * Rough sky-wave travel time from [station] to [grid], in seconds: the fewest F2 hops of at most
     * ~4000 km, each a straight climb to a 300 km layer and back down. 0 when the grid isn't valid.
     */
    fun pathDelaySeconds(grid: String, station: WwvStation): Double {
        val here = gridToLatLon(grid) ?: return 0.0
        val d = greatCircleKm(here.first, here.second, station.lat, station.lon)
        val hops = max(1, ceil(d / 4000).toInt())
        val halfAngle = d / hops / 2 / EARTH_KM
        val r1 = EARTH_KM
        val r2 = EARTH_KM + LAYER_KM
        val leg = sqrt(r1 * r1 + r2 * r2 - 2 * r1 * r2 * cos(halfAngle))
        return 2 * hops * leg / LIGHT_KM_PER_S
    }

    /**
     * WWV bands usually best at a given UTC hour, best first: low bands at night, high bands by day
     * (a rough North American rule of thumb).
     */
    fun wwvFrequenciesBestFirst(utcHour: Int): List<Long> {
        val night = utcHour in 2..11 // roughly 9 pm - 7 am in the continental US
        return if (night) {
            listOf(5_000_000L, 10_000_000L, 2_500_000L, 15_000_000L, 20_000_000L, 25_000_000L)
        } else {
            listOf(10_000_000L, 15_000_000L, 5_000_000L, 20_000_000L, 25_000_000L, 2_500_000L)
        }
    }

    /** The station family broadcasting on [hz], or null if it isn't a time-station frequency. */
    fun familyOf(hz: Long): WwvFamily? = when {
        WWV_FREQUENCIES_HZ.any { it == hz } -> WwvFamily.NIST
        CHU_FREQUENCIES_HZ.any { it == hz } -> WwvFamily.CHU
        else -> null
    }
}

/** Which kind of signal to look for: NIST's (WWV or WWVH), CHU's, or whichever is heard. */
enum class WwvFamily { NIST, CHU, ANY }

/** The stations, with transmitter coordinates (degrees). */
enum class WwvStation(val label: String, val place: String, val tickHz: Double, val lat: Double, val lon: Double) {
    WWV("WWV", "Fort Collins, CO", WwvSignal.WWV_TICK_HZ, 40.678, -105.047),
    WWVH("WWVH", "Kekaha, Kauai, HI", WwvSignal.WWVH_TICK_HZ, 21.988, -159.763),
    CHU("CHU", "Ottawa, ON", WwvSignal.CHU_TONE_HZ, 45.295, -75.757)
}
