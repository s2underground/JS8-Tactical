// Tests adapted from GPS UTC Clock + WWV Decoder (test/wwv_decoder_test.dart),
// https://github.com/doodlecomms/gps_utc_clock, Copyright (c) 2026 Robert Russo, MIT License
// (THIRD_PARTY_NOTICES.md). The CHU tests are new.
package com.js8call.example.wwv

import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.min
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WwvDecoderTest {

    /** Device wall-clock start used by most tests: 14:23:37.25 UTC. */
    private val start = us(2026, 12, 17, 14, 23, 37, 250)

    private fun us(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int, ms: Int = 0): Long =
        ZonedDateTime.of(y, mo, d, h, mi, s, ms * 1_000_000, ZoneOffset.UTC).toInstant().toEpochMilli() * 1000

    /** Runs [seconds] of simulated audio through a decoder in 100 ms buffers, each stamped with its first sample's time. */
    private fun feed(sim: WwvSimulator, seconds: Double, jitterMs: Double = 0.0, seed: Int = 7): WwvDecoder {
        val dec = WwvDecoder(sim.sampleRate)
        val rng = Random(seed)
        val block = sim.sampleRate / 10
        val total = (seconds * sim.sampleRate).toLong()
        var n = 0L
        while (n < total) {
            val x = sim.generate(n, min(block.toLong(), total - n).toInt())
            val jitter = if (jitterMs > 0) ((rng.nextDouble() * 2 - 1) * jitterMs * 1000).toLong() else 0L
            dec.add(x, sim.wallUsOfSample(n) + jitter)
            n += block
        }
        return dec
    }

    private fun decode(sim: WwvSimulator, seconds: Double, grid: String = "", extraDelayS: Double = 0.0, jitterMs: Double = 0.0) =
        feed(sim, seconds, jitterMs).analyse(grid, extraDelayS)

    private fun assertError(r: WwvResult, expected: Double, tolMs: Double = 3.0) {
        assertTrue(r.reason, r.ok)
        assertTrue("got ${r.clockErrorS}, wanted $expected", abs(r.clockErrorS - expected) * 1000 < tolMs)
    }

    private fun sim(
        clockErrorS: Double = 0.0,
        sampleRate: Int = 8000,
        startUs: Long = start,
        wwvAmp: Double = 1.0,
        wwvhAmp: Double = 0.0,
        chuAmp: Double = 0.0,
        noise: Double = 0.2,
        fadeDepth: Double = 0.0,
        wwvhPathDelayS: Double = 0.012,
        pathDelayS: Double = 0.0,
        extraDelayS: Double = 0.0,
        chuPathDelayS: Double = 0.004,
        soundCardDriftPpm: Double = 0.0,
        seed: Int = 1
    ) = WwvSimulator(
        sampleRate = sampleRate,
        startWallUs = startUs,
        clockErrorS = clockErrorS,
        wwvAmp = wwvAmp,
        wwvhAmp = wwvhAmp,
        chuAmp = chuAmp,
        noise = noise,
        fadeDepth = fadeDepth,
        wwvhPathDelayS = wwvhPathDelayS,
        pathDelayS = pathDelayS,
        extraDelayS = extraDelayS,
        chuPathDelayS = chuPathDelayS,
        soundCardDriftPpm = soundCardDriftPpm,
        seed = seed
    )

    @Test
    fun cleanSignalGivesFractionAndWholeSecondsFromTheMinuteTone() {
        val r = decode(sim(0.215), 75.0)
        assertError(r, 0.215)
        assertTrue(r.minuteFound)
        assertNotEquals(WwvCheck.FRACTION, r.check)
        assertEquals(WwvStation.WWV, r.station)
        assertTrue(r.snr > 20)
    }

    @Test
    fun clockOnePointThreeSecondsSlow() = assertError(decode(sim(-1.3), 75.0), -1.3)

    @Test
    fun errorPastThirtySecondsNeedsTheTimeCode() {
        val r = decode(sim(45.12), 135.0)
        assertError(r, 45.12)
        assertEquals(WwvCheck.DATE, r.check)
        assertNotNull(r.bcd)
    }

    @Test
    fun timeCodeReadsTheRightMinuteHourAndDay() {
        val r = decode(sim(-187.5), 140.0)
        assertError(r, -187.5)
        assertEquals(WwvCheck.DATE, r.check)
        val bcd = r.bcd!!
        assertEquals(2026, bcd.year)
        assertEquals(351, bcd.dayOfYear)
        assertEquals(14, bcd.hour)
        assertTrue(bcd.minute in 27..28)
    }

    @Test
    fun weakSignalStillDecodesMoreLoosely() = assertError(decode(sim(0.4, noise = 1.5), 100.0), 0.4, tolMs = 8.0)

    @Test
    fun fadingSignal() = assertError(decode(sim(-0.08, noise = 0.5, fadeDepth = 0.85), 90.0), -0.08, tolMs = 5.0)

    @Test
    fun aSingleMisreadTimeCodeFrameIsNotTrusted() {
        // With this noise seed one bit of the year reads wrong (2022): one frame, unconfirmed, so the
        // minute tone's answer stands.
        val r = decode(sim(-0.08, noise = 0.5, fadeDepth = 0.85, seed = 1), 90.0)
        assertError(r, -0.08)
        assertEquals(WwvCheck.SECONDS, r.check)
        assertNull(r.bcd)
        assertTrue(r.bcdUnconfirmed)
    }

    @Test
    fun timeCodeAgreeingWithTheMinuteToneConfirmsTheDate() {
        val r = decode(sim(0.73), 135.0)
        assertError(r, 0.73)
        assertEquals(WwvCheck.DATE, r.check)
        assertFalse(r.bcdUnconfirmed)
    }

    @Test
    fun noiseAloneGivesNoResult() {
        val r = decode(sim(wwvAmp = 0.0, noise = 1.0), 60.0)
        assertFalse(r.ok)
        assertTrue(r.wwv!!.snr < WwvDecoder.MIN_TICK_SNR)
    }

    @Test
    fun wwvhAloneIsUsedWithItsHigherTicks() {
        val r = decode(sim(0.33, wwvAmp = 0.0, wwvhAmp = 1.0, wwvhPathDelayS = 0.0), 75.0)
        assertError(r, 0.33)
        assertEquals(WwvStation.WWVH, r.station)
    }

    @Test
    fun wwvPreferredWhenBothStationsAreHeard() {
        val r = decode(sim(0.12, wwvhAmp = 0.6), 75.0)
        assertError(r, 0.12)
        assertEquals(WwvStation.WWV, r.station)
    }

    @Test
    fun soundCardRunningFastIsAbsorbedByTheTimestampFit() = assertError(decode(sim(0.05, soundCardDriftPpm = 80.0), 90.0), 0.05)

    @Test
    fun jitteryBufferTimestampsAverageOut() = assertError(decode(sim(-0.6), 90.0, jitterMs = 4.0), -0.6)

    @Test
    fun input48kHzIsDecimatedAndStillExact() = assertError(decode(sim(0.271, sampleRate = 48_000), 75.0), 0.271)

    @Test
    fun input12kHzWorks() = assertError(decode(sim(-0.42, sampleRate = 12_000), 75.0), -0.42)

    @Test
    fun topOfTheHourToneFound() {
        val r = decode(sim(0.02, startUs = us(2026, 12, 17, 14, 59, 40)), 60.0)
        assertError(r, 0.02)
        assertTrue(r.minuteFound)
        assertTrue(r.hourTone)
    }

    @Test
    fun pathDelayFromTheGridSquareAndTheCalibrationDelay() {
        val path = WwvSignal.pathDelaySeconds("FN31", WwvStation.WWV)
        val r = decode(sim(0.1, pathDelayS = path, extraDelayS = 0.035), 75.0, grid = "FN31", extraDelayS = 0.035)
        assertError(r, 0.1)
        assertEquals(path, r.pathDelayS, 1e-9)
    }

    @Test
    fun voiceAnnouncementsAreNotTakenForTheMinuteTone() {
        val r = decode(sim(1.7, startUs = us(2026, 12, 17, 14, 24, 5)), 70.0)
        assertError(r, 1.7)
        assertTrue(r.minuteFound)
    }

    @Test
    fun tooShortARecordingSaysSo() {
        val r = decode(sim(), 5.0)
        assertFalse(r.ok)
        assertTrue(r.reason.contains("need"))
    }

    @Test
    fun aClickOnceASecondIsNotTakenForATick() {
        // A DigiRig-style interface: faint hiss plus a 2-sample click at the same point every second.
        val fs = 8000
        val rnd = Random(7)
        val dec = WwvDecoder(fs)
        val startUs = 1_797_525_877_000_000L
        for (c in 0 until 60 * 10) {
            val buf = FloatArray(fs / 10)
            for (i in buf.indices) {
                val n = c * buf.size + i
                buf[i] = ((rnd.nextDouble() - 0.5) * 0.02).toFloat()
                val ph = n % fs
                if (ph == 7040) buf[i] += 0.6f
                if (ph == 7041) buf[i] -= 0.4f
            }
            dec.add(buf, startUs + c * 100_000L)
        }
        val r = dec.analyse()
        assertFalse(r.ok)
        assertTrue(r.reason, r.reason.contains("click"))
    }

    // ---------------------------------------------------------------- CHU

    @Test
    fun chuCleanSignalGivesFractionAndWholeSeconds() {
        val s = sim(0.215, wwvAmp = 0.0, chuAmp = 1.0, chuPathDelayS = 0.0)
        val r = feed(s, 75.0).analyseChu()
        assertError(r, 0.215)
        assertEquals(WwvStation.CHU, r.station)
        assertTrue(r.minuteFound)
        assertEquals(WwvCheck.SECONDS, r.check)
    }

    @Test
    fun chuSlowClockAndPathDelay() {
        val path = WwvSignal.pathDelaySeconds("EN82", WwvStation.CHU)
        val s = sim(-1.37, wwvAmp = 0.0, chuAmp = 1.0, chuPathDelayS = path)
        assertError(feed(s, 75.0).analyseChu(grid = "EN82"), -1.37)
    }

    @Test
    fun chuWeakAndFading() {
        val s = sim(0.61, wwvAmp = 0.0, chuAmp = 1.0, chuPathDelayS = 0.0, noise = 1.0, fadeDepth = 0.7)
        assertError(feed(s, 100.0).analyseChu(), 0.61, tolMs = 8.0)
    }

    @Test
    fun chuAt48kHz() {
        val s = sim(-0.093, sampleRate = 48_000, wwvAmp = 0.0, chuAmp = 1.0, chuPathDelayS = 0.0)
        assertError(feed(s, 75.0).analyseChu(), -0.093)
    }

    @Test
    fun chuTopOfTheHour() {
        val s = sim(0.04, startUs = us(2026, 12, 17, 14, 59, 35), wwvAmp = 0.0, chuAmp = 1.0, chuPathDelayS = 0.0)
        val r = feed(s, 75.0).analyseChu()
        assertError(r, 0.04)
        assertTrue(r.minuteFound)
        assertTrue(r.hourTone)
    }

    @Test
    fun chuIsNotTakenForWwvAndWwvIsNotTakenForChu() {
        val chuAudio = feed(sim(0.3, wwvAmp = 0.0, chuAmp = 1.0, chuPathDelayS = 0.0), 60.0)
        val asWwv = chuAudio.analyse()
        assertFalse("CHU audio decoded as WWV: ${asWwv.clockErrorS}", asWwv.ok)
        val wwvAudio = feed(sim(0.3), 60.0)
        val asChu = wwvAudio.analyseChu()
        assertFalse("WWV audio decoded as CHU: ${asChu.clockErrorS}", asChu.ok)
    }

    @Test
    fun anyFamilyFindsWhicheverIsOnTheAir() {
        val chu = feed(sim(0.25, wwvAmp = 0.0, chuAmp = 1.0, chuPathDelayS = 0.0), 75.0).analyse(WwvFamily.ANY)
        assertError(chu, 0.25)
        assertEquals(WwvStation.CHU, chu.station)
        val wwv = feed(sim(-0.25), 75.0).analyse(WwvFamily.ANY)
        assertError(wwv, -0.25)
        assertEquals(WwvStation.WWV, wwv.station)
    }

    @Test
    fun chuNoiseAloneGivesNoResult() {
        val r = feed(sim(wwvAmp = 0.0, noise = 1.0), 60.0).analyseChu()
        assertFalse(r.ok)
    }

    // ---------------------------------------------------------- grid squares

    @Test
    fun fn31IsInConnecticut() {
        val p = WwvSignal.gridToLatLon("FN31")!!
        assertEquals(41.5, p.first, 0.01)
        assertEquals(-73.0, p.second, 0.01)
    }

    @Test
    fun sixCharacterSquare() {
        val p = WwvSignal.gridToLatLon("fn31pr")!!
        assertEquals(41.729, p.first, 0.01)
        assertEquals(-72.708, p.second, 0.01)
    }

    @Test
    fun notAGridSquare() {
        assertNull(WwvSignal.gridToLatLon("hello"))
        assertNull(WwvSignal.gridToLatLon("ZZ99"))
        assertEquals(0.0, WwvSignal.pathDelaySeconds("", WwvStation.WWV), 0.0)
    }

    @Test
    fun pathDelayFromTheEastCoastIsAroundTenMs() {
        val d = WwvSignal.pathDelaySeconds("FN31", WwvStation.WWV) * 1000
        assertTrue("$d", d in 7.0..13.0)
    }

    @Test
    fun familiesByFrequency() {
        assertEquals(WwvFamily.NIST, WwvSignal.familyOf(10_000_000))
        assertEquals(WwvFamily.CHU, WwvSignal.familyOf(7_850_000))
        assertNull(WwvSignal.familyOf(7_078_000))
    }

    @Test
    fun markersInTheWrongPlaceAreCaught() {
        val sym = arrayOfNulls<Char>(60)
        for (m in WwvSignal.MARKER_SECONDS) sym[(m + 7) % 60] = 'P'
        assertTrue(WwvDecoder.markersMisplaced(sym))
        val right = arrayOfNulls<Char>(60)
        for (m in WwvSignal.MARKER_SECONDS) right[m] = 'P'
        assertFalse(WwvDecoder.markersMisplaced(right))
    }

    @Test
    fun wrapKeepsValuesAroundZero() {
        assertEquals(0.3, WwvDecoder.wrap(-0.7, 1.0), 1e-12)
        assertEquals(-0.3, WwvDecoder.wrap(0.7, 1.0), 1e-12)
        assertEquals(-15.0, WwvDecoder.wrap(45.0, 60.0), 1e-12)
    }
}
