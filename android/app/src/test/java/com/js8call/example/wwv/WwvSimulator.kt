// SPDX-License-Identifier: MIT AND GPL-3.0-or-later
//
// Adapted from GPS UTC Clock + WWV Decoder (lib/wwv/wwv_sim.dart),
// https://github.com/doodlecomms/gps_utc_clock
// Copyright (c) 2026 Robert Russo. Used under the MIT License; the notice is kept in
// THIRD_PARTY_NOTICES.md. Ported to Kotlin for JS8-Tactical, with CHU added; changes are GPL-3.0.
package com.js8call.example.wwv

import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * What an AM / USB receiver tuned to WWV, WWVH or CHU would put out, so the whole decode path can be
 * tested with no radio.
 */
class WwvSimulator(
    val sampleRate: Int,
    /** Device wall-clock time (µs since the epoch) at which sample 0 is taken. */
    val startWallUs: Long,
    /** Device clock minus true time (+ = device fast). */
    val clockErrorS: Double = 0.0,
    val pathDelayS: Double = 0.0,
    val extraDelayS: Double = 0.0,
    val wwvAmp: Double = 1.0,
    val wwvhAmp: Double = 0.0,
    val chuAmp: Double = 0.0,
    val wwvhPathDelayS: Double = 0.012,
    val chuPathDelayS: Double = 0.004,
    /** Standard deviation of the white noise (the tick is amplitude 1). */
    val noise: Double = 0.2,
    val bcdAmp: Double = 0.5,
    val voice: Boolean = true,
    val backgroundTones: Boolean = true,
    /** Slow fading: 0 = none, 0.9 = drops to 10%. */
    val fadeDepth: Double = 0.0,
    val fadePeriodS: Double = 7.0,
    /** The sound card's sample clock runs this many ppm fast against the device clock. */
    val soundCardDriftPpm: Double = 0.0,
    seed: Int = 1
) {
    private val rng = Random(seed)
    private val origin = startWallUs / 1_000_000L
    private val bcdCache = HashMap<Long, Array<String>>()
    private var spareGauss: Double? = null

    /** Device wall-clock time (µs) at which sample [n] is taken: what an exact audio timestamp reports. */
    fun wallUsOfSample(n: Long): Long {
        val period = 1e6 / (sampleRate * (1 + soundCardDriftPpm * 1e-6))
        return startWallUs + (n * period).roundToLong()
    }

    /** [count] samples from sample index [start] (call with increasing starts to stream). */
    fun generate(start: Long, count: Int): FloatArray {
        val out = FloatArray(count)
        val startRel = (startWallUs - origin * 1_000_000L) / 1e6
        val period = 1 / (sampleRate * (1 + soundCardDriftPpm * 1e-6))
        for (k in 0 until count) {
            val tDevice = startRel + (start + k) * period
            val tTrue = tDevice - clockErrorS
            var v = 0.0
            if (wwvAmp > 0) v += wwvAmp * station(tTrue - pathDelayS - extraDelayS, WwvStation.WWV)
            if (wwvhAmp > 0) v += wwvhAmp * station(tTrue - wwvhPathDelayS - extraDelayS, WwvStation.WWVH)
            if (chuAmp > 0) v += chuAmp * chu(tTrue - chuPathDelayS - extraDelayS)
            if (noise > 0) v += noise * gauss()
            out[k] = v.toFloat()
        }
        return out
    }

    private fun fade(u: Double) = if (fadeDepth > 0) 1 - fadeDepth * (0.5 + 0.5 * sin(2 * PI * u / fadePeriodS)) else 1.0

    /** One NIST station's audio at emission time [u] (seconds after the origin). */
    private fun station(u: Double, st: WwvStation): Double {
        val whole = kotlin.math.floor(u).toLong()
        val f = u - whole
        val epochSecond = origin + whole
        val s = Math.floorMod(epochSecond, 60L).toInt()
        val minuteStart = epochSecond - s
        val minuteOfHour = Math.floorMod(epochSecond / 60, 60L)
        var v = 0.0
        // seconds tick (5 ms), none at :29 and :59; second :00 has the long tone
        if (s == 0) {
            if (f < WwvSignal.MINUTE_TONE_SECONDS) {
                val hz = if (minuteOfHour == 0L) WwvSignal.HOUR_TONE_HZ else st.tickHz
                v += sin(2 * PI * hz * f)
            }
        } else if (f < WwvSignal.TICK_SECONDS && s !in WwvSignal.NO_TICK_SECONDS) {
            v += sin(2 * PI * st.tickHz * f)
        }
        // 100 Hz BCD time code (quiet in the 40 ms around each tick)
        if (bcdAmp > 0 && f >= 0.03 && f < 0.99) {
            val high = when (bcdFrame(minuteStart)[s]) {
                "P" -> 0.8
                "1" -> 0.5
                "0" -> 0.2
                else -> 0.0
            }
            val level = if (f < high) 1.0 else 0.18 // ~15 dB lower between pulses
            v += bcdAmp * level * sin(2 * PI * WwvSignal.BCD_HZ * u)
        }
        // 500 / 600 Hz programme tones, alternate minutes, outside the tick zone
        if (backgroundTones && st == WwvStation.WWV && s in 1..44 && f >= 0.03 && f < 0.99) {
            val hz = if ((epochSecond / 60) % 2 == 0L) 600.0 else 500.0
            v += 0.4 * sin(2 * PI * hz * u)
        }
        val inVoice = if (st == WwvStation.WWV) s in 52..58 else s in 45..51
        if (voice && inVoice && f >= 0.03 && f < 0.99) v += voiceAt(u)
        return v * fade(u)
    }

    /** CHU's audio at emission time [u]: 1000 Hz pulses whose leading edge is the second. */
    private fun chu(u: Double): Double {
        val whole = kotlin.math.floor(u).toLong()
        val f = u - whole
        val epochSecond = origin + whole
        val s = Math.floorMod(epochSecond, 60L).toInt()
        val minuteOfHour = Math.floorMod(epochSecond / 60, 60L)
        val topOfHour = minuteOfHour == 0L
        val length = when {
            s == 0 && topOfHour -> 1.0

            s == 0 -> WwvSignal.CHU_MINUTE_PULSE_SECONDS

            topOfHour && s in 1..9 -> 0.0

            // 9 s of silence after the hour pulse
            s == 29 -> 0.0

            s in 31..39 || s in 51..59 -> 0.01

            else -> WwvSignal.CHU_PULSE_SECONDS
        }
        var v = 0.0
        if (f < length) v += sin(2 * PI * WwvSignal.CHU_TONE_HZ * f)
        // FSK time code after the tick in :31-:39 (Bell 103: 2025 / 2225 Hz, made-up bits)
        if (s in 31..39 && f >= 0.01 && f < 0.5) {
            val bit = ((f * 300).toInt() + s) % 3 == 0
            v += 0.6 * sin(2 * PI * (if (bit) 2225.0 else 2025.0) * u)
        }
        if (voice && s in 51..59 && f >= 0.02 && f < 0.99) v += voiceAt(u)
        return v * fade(u)
    }

    /** Voice: harmonics of a wandering pitch, in syllables. */
    private fun voiceAt(u: Double): Double {
        val pitch = 150 + 35 * sin(2 * PI * 0.6 * u)
        val env = max(0.0, sin(2 * PI * 3.1 * u))
        var w = 0.0
        for (h in 1..18) w += sin(2 * PI * h * pitch * u + h) / h.toDouble().pow(0.6)
        return 0.35 * env * w
    }

    /** The 60 WWV time code symbols sent in the minute starting at [minuteStart] (UTC epoch seconds). */
    private fun bcdFrame(minuteStart: Long): Array<String> = bcdCache.getOrPut(minuteStart) {
        val t = Instant.ofEpochSecond(minuteStart).atZone(ZoneOffset.UTC)
        val values = mapOf(
            "yearUnits" to t.year % 10,
            "yearTens" to (t.year % 100) / 10 * 10,
            "minutes" to t.minute,
            "hours" to t.hour,
            "day" to t.dayOfYear
        )
        val frame = Array(60) { "0" }
        frame[0] = ""
        for (m in WwvSignal.MARKER_SECONDS) frame[m] = "P"
        for ((name, bits) in WwvSignal.BCD_FIELDS) {
            var remaining = values.getValue(name)
            for ((sec, weight) in bits.reversed()) {
                if (remaining >= weight) {
                    frame[sec] = "1"
                    remaining -= weight
                }
            }
        }
        frame
    }

    private fun gauss(): Double {
        spareGauss?.let {
            spareGauss = null
            return it
        }
        var u: Double
        var v: Double
        var s: Double
        do {
            u = rng.nextDouble() * 2 - 1
            v = rng.nextDouble() * 2 - 1
            s = u * u + v * v
        } while (s >= 1 || s == 0.0)
        val m = sqrt(-2 * ln(s) / s)
        spareGauss = v * m
        return u * m
    }
}
