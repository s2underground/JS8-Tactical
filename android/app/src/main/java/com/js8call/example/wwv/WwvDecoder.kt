// SPDX-License-Identifier: MIT AND GPL-3.0-or-later
//
// Adapted from GPS UTC Clock + WWV Decoder (lib/wwv/wwv_decoder.dart),
// https://github.com/doodlecomms/gps_utc_clock
// Copyright (c) 2026 Robert Russo. Used under the MIT License; the notice is kept in
// THIRD_PARTY_NOTICES.md. Ported to Kotlin for JS8-Tactical; the CHU decoder and the long-tone
// guard are additions, GPL-3.0.
package com.js8call.example.wwv

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** How well a result was checked. */
enum class WwvCheck {
    /** Only the fraction of a second is known (no minute marker heard yet). */
    FRACTION,

    /** Whole seconds from the minute marker (assumes the clock is within ±30 s). */
    SECONDS,

    /** WWV's time code was read too: minute, hour and date confirmed. */
    DATE
}

class TickFit(val station: WwvStation) {
    var snr = 0.0

    /**
     * Unwrapped arrival phase of the tick's start, in seconds after the device's whole second, as a
     * straight line in device time: phase(t) = phaseAtZero + slope * t.
     */
    var phaseAtZero = Double.NaN
    var slope = 0.0
    var spreadMs = Double.NaN
    var chunksUsed = 0

    /** Height of the same spike at [WwvDecoder.CLICK_CHECK_HZ] relative to the tick: ~0 for a tick, ~1 for a click. */
    var clickRatio = 0.0
    val clicks: Boolean get() = clickRatio > WwvDecoder.MAX_CLICK_RATIO

    /** The tone stays on well after the "tick": CHU's long pulses, not a WWV tick. */
    var longTone = false
    var ok = false
    fun phaseAt(t: Double) = phaseAtZero + slope * t
}

data class WwvBcd(val year: Int, val dayOfYear: Int, val hour: Int, val minute: Int) {
    /** UTC start of the minute the code names, in epoch seconds. */
    val utcEpochSeconds: Long
        get() = java.time.LocalDate.of(year, 1, 1).toEpochDay().let { day0 ->
            (day0 + dayOfYear - 1) * 86_400L + hour * 3_600L + minute * 60L
        }

    override fun toString() = String.format(java.util.Locale.US, "%02d:%02d UTC, day %d of %d", hour, minute, dayOfYear, year)
}

class WwvResult {
    var ok = false
    var reason = ""
    var station = WwvStation.WWV
    var snr = 0.0
    var spreadMs = Double.NaN

    /** Device clock minus true UTC, in seconds (+ = device fast), at the end of the recording. */
    var clockErrorS = Double.NaN
    var fractionErrorS = Double.NaN
    var check = WwvCheck.FRACTION
    var minuteFound = false
    var minuteSuspect = false
    var hourTone = false
    var bcd: WwvBcd? = null

    /** A time code frame was read but nothing confirmed it (it named a minute the minute tone didn't). */
    var bcdUnconfirmed = false
    var pathDelayS = 0.0
    var secondsHeard = 0.0
    var wwv: TickFit? = null
    var wwvh: TickFit? = null
    var chu: TickFit? = null

    /** The fit the result came from. */
    val fit: TickFit?
        get() = when (station) {
            WwvStation.WWV -> wwv
            WwvStation.WWVH -> wwvh
            WwvStation.CHU -> chu
        }

    /** The correction to add to the device clock to get UTC. */
    val correctionS: Double get() = -clockErrorS
}

/**
 * Complex demodulator at one tone frequency with a boxcar (moving average) of [window] samples.
 * Keeps the magnitude (or its square), at every sample or every [decimate] samples.
 */
private class ToneEnvelope(fs: Int, hz: Double, val window: Int, val decimate: Int = 1, capacity: Int, val squared: Boolean = false) {
    private val period = period(fs, hz)
    private val cosT = DoubleArray(period) { n -> cos(2 * PI * hz * n / fs) }
    private val sinT = DoubleArray(period) { n -> -sin(2 * PI * hz * n / fs) }
    private val re = DoubleArray(window)
    private val im = DoubleArray(window)
    val data = FloatArray(capacity / decimate + 1)
    var length = 0
    private var sr = 0.0
    private var si = 0.0
    private var pos = 0
    private var seen = 0L
    private var phase = 0

    /** Sample index of the window centre for data[j]. */
    fun centreOf(j: Int): Double = j.toDouble() * decimate + (decimate - 1) - (window - 1) / 2.0

    fun push(x: Double) {
        val r = x * cosT[phase]
        val i = x * sinT[phase]
        phase = if (phase + 1 == period) 0 else phase + 1
        sr += r - re[pos]
        si += i - im[pos]
        re[pos] = r
        im[pos] = i
        pos = if (pos + 1 == window) 0 else pos + 1
        seen++
        if (seen % 65_536L == 0L) resum() // keep rounding error from building up
        if (seen % decimate == 0L && length < data.size) {
            val m2 = (sr * sr + si * si) / (window.toDouble() * window)
            data[length++] = (if (squared) m2 else sqrt(m2)).toFloat()
        }
    }

    private fun resum() {
        sr = 0.0
        si = 0.0
        for (k in 0 until window) {
            sr += re[k]
            si += im[k]
        }
    }

    companion object {
        fun period(fs: Int, hz: Double): Int {
            val f = hz.roundToInt()
            tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
            return fs / gcd(fs, f)
        }
    }
}

/**
 * WWV / WWVH / CHU decoder: finds the seconds ticks (CHU: the leading edge of its pulses), the minute
 * marker and WWV's 100 Hz BCD time code in receiver audio, and works out how far the device clock is
 * from UTC.
 *
 * Streaming: feed audio with [add] as it arrives (each buffer with the device wall-clock time of its
 * first sample) and call [analyse] whenever a fresh estimate is wanted. Plain Kotlin with no Android
 * classes; not thread-safe (use it from one thread).
 *
 * How the time is worked out:
 *  - the tick envelope is folded over the device's own seconds, in 10 s chunks; where each fold peaks
 *    says where in the device's second the tick arrives, and a straight line through the chunks
 *    absorbs any drift between the device clock and the station. That gives the fraction of a second.
 *  - the minute marker (WWV's 800 ms tone, CHU's 500 ms pulse) pins the whole seconds to the
 *    nearest minute (a clock 45 s fast would look 15 s slow).
 *  - WWV's BCD time code names the minute, which pins everything else.
 */
class WwvDecoder(sampleRate: Int, val maxSeconds: Int = 200) {
    val inputRate = sampleRate
    private val decim = if (sampleRate > 12_000) sampleRate / 8_000 else 1

    /** Rate the decoder works at (the input, decimated to ~8 kHz if faster). */
    val fs = inputRate / decim

    private val capacity = fs * maxSeconds
    private val lowDecim = max(1, fs / LOW_RATE)
    private fun win(s: Double) = max(1, (s * fs).roundToInt())

    private val tick = mapOf(
        WwvStation.WWV to ToneEnvelope(fs, WwvSignal.WWV_TICK_HZ, win(WwvSignal.TICK_SECONDS), capacity = capacity, squared = true),
        WwvStation.WWVH to ToneEnvelope(fs, WwvSignal.WWVH_TICK_HZ, win(WwvSignal.TICK_SECONDS), capacity = capacity, squared = true)
    )
    private val tone = mapOf(
        WwvStation.WWV to ToneEnvelope(fs, WwvSignal.WWV_TICK_HZ, win(0.05), decimate = lowDecim, capacity = capacity),
        WwvStation.WWVH to ToneEnvelope(fs, WwvSignal.WWVH_TICK_HZ, win(0.05), decimate = lowDecim, capacity = capacity)
    )
    private val click = ToneEnvelope(fs, CLICK_CHECK_HZ, win(WwvSignal.TICK_SECONDS), capacity = capacity, squared = true)
    private val hour = ToneEnvelope(fs, WwvSignal.HOUR_TONE_HZ, win(0.05), decimate = lowDecim, capacity = capacity)
    private val bcd = ToneEnvelope(fs, WwvSignal.BCD_HZ, win(0.04), decimate = lowDecim, capacity = capacity)

    // CHU's tone is WWV's tick frequency: the same envelopes serve both.
    private fun tickEnv(st: WwvStation) = tick.getValue(if (st == WwvStation.CHU) WwvStation.WWV else st)
    private fun toneEnv(st: WwvStation) = tone.getValue(if (st == WwvStation.CHU) WwvStation.WWV else st)

    private var n = 0 // samples consumed (at fs)
    private var inputCount = 0L // samples received (at inputRate)
    private var decimAcc = 0.0
    private var decimFill = 0
    private var dcEstimate = 0.0
    private var levelSq = 0.0

    // timing anchors: (sample index at fs, device wall clock µs after the origin)
    private val anchorIdx = ArrayList<Double>()
    private val anchorWall = ArrayList<Double>()
    private var originUs: Long? = null // whole epoch second the relative times are counted from

    val full: Boolean get() = n >= fs * maxSeconds
    val secondsHeard: Double get() = n.toDouble() / fs

    /** Input level, dB relative to full scale (samples in ±1). */
    val levelDbfs: Double get() = 10 * ln(levelSq + 1e-12) / ln(10.0)

    /** Feed [samples] (±1 nominal) whose first sample was taken at device wall-clock [firstSampleWallUs]. */
    fun add(samples: FloatArray, firstSampleWallUs: Long, count: Int = samples.size) {
        if (full || count <= 0) return
        val origin = originUs ?: ((firstSampleWallUs / 1_000_000L) * 1_000_000L).also { originUs = it }
        // Anchor this buffer's timestamp to decimated sample m (the block input sample g0 falls in):
        // block m is the mean of input samples m*D .. m*D+D-1, so its centre is (m*D + (D-1)/2 - g0)
        // inputs from here.
        val g0 = inputCount
        val m = g0 / decim
        val usPerInput = 1e6 / inputRate
        anchorIdx += m.toDouble()
        anchorWall += (firstSampleWallUs - origin) + (m * decim + (decim - 1) / 2.0 - g0) * usPerInput
        var sq = 0.0
        for (k in 0 until count) {
            val s = samples[k].toDouble()
            inputCount++
            sq += s * s
            if (decim == 1) {
                push(s)
            } else {
                decimAcc += s
                if (++decimFill == decim) {
                    push(decimAcc / decim)
                    decimAcc = 0.0
                    decimFill = 0
                }
            }
            if (full) break
        }
        val ms = sq / count
        levelSq = if (levelSq == 0.0) ms else 0.7 * levelSq + 0.3 * ms
    }

    private fun push(x: Double) {
        // remove DC (slow high-pass) so the 100 Hz demodulator isn't swamped
        dcEstimate += (x - dcEstimate) * 0.001
        val v = x - dcEstimate
        tick.getValue(WwvStation.WWV).push(v)
        tick.getValue(WwvStation.WWVH).push(v)
        click.push(v)
        tone.getValue(WwvStation.WWV).push(v)
        tone.getValue(WwvStation.WWVH).push(v)
        hour.push(v)
        bcd.push(v)
        n++
    }

    // ---------------------------------------------------------------- timing

    private data class Timing(val a: Double, val b: Double, val residualMs: Double)

    /**
     * Straight-line fit of device time (seconds after the origin) against sample index, from the
     * buffer timestamps. Jitter averages out; a sound card running a little fast or slow is absorbed.
     */
    private fun timing(): Timing {
        val nominal = 1.0 / fs
        val count = anchorIdx.size
        if (count == 0) return Timing(0.0, nominal, 0.0)
        if (count < 3) return Timing(anchorWall[0] / 1e6 - anchorIdx[0] * nominal, nominal, 0.0)
        var keep = BooleanArray(count) { true }
        var a = 0.0
        var b = nominal
        var rms = 0.0
        for (pass in 0 until 2) {
            var sx = 0.0
            var sy = 0.0
            var sxx = 0.0
            var sxy = 0.0
            var m = 0
            val x0 = anchorIdx[0]
            val y0 = anchorWall[0] / 1e6
            for (k in 0 until count) {
                if (!keep[k]) continue
                val x = anchorIdx[k] - x0
                val y = anchorWall[k] / 1e6 - y0
                sx += x
                sy += y
                sxx += x * x
                sxy += x * y
                m++
            }
            val den = m * sxx - sx * sx
            if (m < 3 || den <= 0) break
            b = (m * sxy - sx * sy) / den
            val a0 = (sy - b * sx) / m
            a = y0 + a0 - b * x0
            var ss = 0.0
            val res = DoubleArray(count)
            for (k in 0 until count) {
                val r = anchorWall[k] / 1e6 - (a + b * anchorIdx[k])
                res[k] = r
                if (keep[k]) ss += r * r
            }
            rms = sqrt(ss / m)
            // drop wild timestamps (a scheduling hiccup) and fit again
            val limit = max(3 * rms, 0.002)
            keep = BooleanArray(count) { abs(res[it]) <= limit }
        }
        // a slope far from nominal means the timestamps are nonsense: trust fs
        if (abs(b / nominal - 1) > 0.01) {
            b = nominal
            var s = 0.0
            for (k in 0 until count) s += anchorWall[k] / 1e6 - b * anchorIdx[k]
            a = s / count
        }
        return Timing(a, b, rms * 1000)
    }

    // ----------------------------------------------------------------- ticks

    /** Device seconds (relative to the origin) whose 1-second span is entirely covered. */
    private fun fullSeconds(tm: Timing): Pair<Int, Int> {
        val t0 = tm.a
        val t1 = tm.a + tm.b * (n - 1)
        return ceil(t0).toInt() to floor(t1).toInt() - 1
    }

    /** Seconds that are mostly long tone or speech (minute tone, voice): left out of the fold. */
    private fun loudSeconds(env: ToneEnvelope, tm: Timing, first: Int, last: Int): Set<Int> {
        val levels = LinkedHashMap<Int, Double>()
        for (k in first..last) meanLow(env, tm, k + 0.05, k + 0.95)?.let { levels[k] = it }
        if (levels.size < 5) return emptySet()
        val median = levels.values.sorted()[levels.size / 2]
        return levels.filterValues { it > 3 * median + 1e-9 }.keys
    }

    /**
     * Folds a full-rate envelope over device seconds [first, last] (inclusive), skipping [skip]. Mean
     * in 1 ms bins (window centre times); [amplitude] takes the square root of a squared envelope.
     */
    private fun fold(env: ToneEnvelope, tm: Timing, first: Int, last: Int, skip: Set<Int>, amplitude: Boolean = false): DoubleArray {
        val sum = DoubleArray(FOLD_BINS)
        val cnt = IntArray(FOLD_BINS)
        val w2 = (env.window - 1) / 2.0
        var j0 = floor((first - tm.a) / tm.b + w2).toInt()
        var j1 = ceil((last + 1 - tm.a) / tm.b + w2).toInt()
        j0 = max(j0, env.window - 1)
        j1 = min(j1, env.length - 1)
        for (j in j0..j1) {
            val t = tm.a + tm.b * (j - w2)
            val k = floor(t).toInt()
            if (k < first || k > last || k in skip) continue
            var bin = floor((t - k) * FOLD_BINS).toInt()
            if (bin >= FOLD_BINS) bin = FOLD_BINS - 1
            val v = env.data[j].toDouble()
            sum[bin] += if (amplitude) sqrt(max(0.0, v)) else v
            cnt[bin]++
        }
        for (i in 0 until FOLD_BINS) sum[i] = if (cnt[i] > 0) sum[i] / cnt[i] else 0.0
        return sum
    }

    /** Peak position (seconds, tick centre) and SNR of a fold. */
    private fun peak(fold: DoubleArray): Pair<Double, Double> {
        var best = 0
        for (i in 1 until fold.size) if (fold[i] > fold[best]) best = i
        val size = fold.size
        val a = fold[(best - 1 + size) % size]
        val b = fold[best]
        val c = fold[(best + 1) % size]
        val d = a - 2 * b + c
        val frac = if (d != 0.0) 0.5 * (a - c) / d else 0.0
        val phase = (best + 0.5 + frac) / size
        return phase to snrAway(fold, b, intArrayOf(best))
    }

    /** (value - median) / std of the bins more than 50 ms from every bin in [near]. */
    private fun snrAway(fold: DoubleArray, value: Double, near: IntArray): Double {
        val size = fold.size
        val away = ArrayList<Double>(size)
        for (i in 0 until size) {
            val far = near.all { p ->
                val dist = abs(i - p)
                min(dist, size - dist) > size * 0.05
            }
            if (far) away += fold[i]
        }
        if (away.isEmpty()) return 0.0
        away.sort()
        val median = away[away.size / 2]
        val mean = away.average()
        var varSum = 0.0
        for (v in away) varSum += (v - mean) * (v - mean)
        val std = sqrt(varSum / away.size)
        return if (std > 0) (value - median) / std else 0.0
    }

    private fun fitTicks(st: WwvStation, tm: Timing): TickFit {
        val fit = TickFit(st)
        val (first, last) = fullSeconds(tm)
        if (last - first + 1 < CHUNK_SECONDS) return fit
        val skip = loudSeconds(toneEnv(st), tm, first, last)
        val env = tickEnv(st)

        // strength over everything heard so far (also what the live meter shows)
        val all = fold(env, tm, first, last, skip)
        val (allPhase, allSnr) = peak(all)
        fit.snr = allSnr
        fit.clickRatio = clickRatio(all, fold(click, tm, first, last, skip))
        fit.longTone = longTone(fold(env, tm, first, last, skip, amplitude = true), allPhase - WwvSignal.TICK_SECONDS / 2)

        val times = ArrayList<Double>()
        val phases = ArrayList<Double>()
        var c = first
        while (c + CHUNK_SECONDS - 1 <= last) {
            val (p, snr) = peak(fold(env, tm, c, c + CHUNK_SECONDS - 1, skip))
            if (snr >= MIN_TICK_SNR) {
                times += c + CHUNK_SECONDS / 2.0
                phases += p - WwvSignal.TICK_SECONDS / 2 // centre -> start of the tick
            }
            c += CHUNK_SECONDS
        }
        if (!fitPhaseLine(fit, times, phases, (last - first + 1) / CHUNK_SECONDS)) return fit
        fit.ok = fit.snr >= MIN_TICK_SNR && fit.spreadMs <= MAX_SPREAD_MS && !fit.clicks && !fit.longTone
        return fit
    }

    /**
     * A straight line through chunk phases (seconds after the device's whole second) against chunk
     * times; false if too few chunks were usable.
     */
    private fun fitPhaseLine(fit: TickFit, times: List<Double>, phases: List<Double>, chunks: Int): Boolean {
        if (times.isEmpty() || times.size < max(1, chunks / 2)) return false
        // unwrap around the median so chunks either side of the boundary agree
        val ref = phases.sorted()[phases.size / 2]
        var p = phases.map { ref + wrap(it - ref, 1.0) }
        var t = times.toList()
        var line = line(t, p)
        if (t.size >= 3) {
            // drop chunks far off the line and fit again
            val keep = t.indices.filter { i -> abs(p[i] - (line.a + line.b * t[i])) <= max(MAX_SPREAD_MS / 1000, 3 * line.std) }
            if (keep.size >= 3 && keep.size < t.size) {
                t = keep.map { t[it] }
                p = keep.map { p[it] }
                line = line(t, p)
            }
        }
        var icpt = line.a
        var slope = line.b
        // a slope of more than 50 ppm isn't a real clock: average instead
        if (abs(slope) > 50e-6) {
            slope = 0.0
            icpt = p.average()
        }
        fit.phaseAtZero = icpt
        fit.slope = slope
        fit.spreadMs = line.std * 1000
        fit.chunksUsed = t.size
        return true
    }

    /**
     * The tone stays up through 20-250 ms after the tick's start at least twice as strong as late in
     * the second: CHU's 300 ms pulses rather than WWV's 5 ms tick. [fold] is an amplitude fold.
     */
    private fun longTone(fold: DoubleArray, start: Double): Boolean {
        val on = meanFold(fold, start + 0.02, start + 0.25)
        val off = meanFold(fold, start + 0.6, start + 0.95)
        return on > 2 * off + 1e-12
    }

    /** Mean of a 1 ms fold over [t0, t1) seconds of the second (wrapping round). */
    private fun meanFold(fold: DoubleArray, t0: Double, t1: Double): Double {
        val i0 = floor(t0 * FOLD_BINS).toInt()
        val i1 = floor(t1 * FOLD_BINS).toInt()
        if (i1 <= i0) return 0.0
        var s = 0.0
        for (i in i0 until i1) s += fold[Math.floorMod(i, FOLD_BINS)]
        return s / (i1 - i0)
    }

    // ------------------------------------------------------------------- CHU

    /**
     * Leading edge of CHU's pulses in an amplitude fold: where the 1000 Hz level rises fastest.
     * Returns (pulse start in seconds, edge SNR).
     */
    private fun edge(fold: DoubleArray): Pair<Double, Double> {
        val size = fold.size
        // d[i]: mean of the EDGE_SPAN bins from i on, minus the mean of the EDGE_SPAN bins before i
        val prefix = DoubleArray(2 * size + 1)
        for (i in 0 until 2 * size) prefix[i + 1] = prefix[i] + fold[i % size]
        fun sumFrom(i: Int, count: Int): Double {
            val s = Math.floorMod(i, size)
            return prefix[s + count] - prefix[s]
        }
        val d = DoubleArray(size) { i -> (sumFrom(i, EDGE_SPAN) - sumFrom(i - EDGE_SPAN, EDGE_SPAN)) / EDGE_SPAN }
        var best = 0
        var worst = 0
        for (i in 1 until size) {
            if (d[i] > d[best]) best = i
            if (d[i] < d[worst]) worst = i
        }
        val a = d[(best - 1 + size) % size]
        val b = d[best]
        val c = d[(best + 1) % size]
        val den = a - 2 * b + c
        val frac = if (den != 0.0) 0.5 * (a - c) / den else 0.0
        // d[i] compares bins i.. with bins ..i-1: a rise centred on bin i's start (bin centres are at +0.5 ms,
        // so the step between bins i-1 and i sits at i ms)
        val phase = (best + frac) / size
        // noise: the rate of change away from both the rise and the fall
        return phase to snrAway(d, b, intArrayOf(best, worst))
    }

    private fun fitChu(tm: Timing): TickFit {
        val fit = TickFit(WwvStation.CHU)
        val (first, last) = fullSeconds(tm)
        if (last - first + 1 < CHUNK_SECONDS) return fit
        val env = tickEnv(WwvStation.CHU)
        val skip = loudSeconds(toneEnv(WwvStation.CHU), tm, first, last)
        val all = fold(env, tm, first, last, skip, amplitude = true)
        val (allPhase, allSnr) = edge(all)
        fit.snr = allSnr
        fit.longTone = longTone(all, allPhase)

        val times = ArrayList<Double>()
        val phases = ArrayList<Double>()
        var c = first
        while (c + CHUNK_SECONDS - 1 <= last) {
            val (p, snr) = edge(fold(env, tm, c, c + CHUNK_SECONDS - 1, skip, amplitude = true))
            if (snr >= MIN_TICK_SNR) {
                times += c + CHUNK_SECONDS / 2.0
                phases += p
            }
            c += CHUNK_SECONDS
        }
        if (!fitPhaseLine(fit, times, phases, (last - first + 1) / CHUNK_SECONDS)) return fit
        fit.ok = fit.snr >= MIN_TICK_SNR && fit.spreadMs <= MAX_SPREAD_MS && fit.longTone
        return fit
    }

    /** CHU's minute pulse (500 ms) or hour pulse (a full second, then silence) at second [k]; null if neither. */
    private fun chuMarker(tm: Timing, fit: TickFit, k: Int): Boolean? {
        val env = toneEnv(WwvStation.CHU)
        val t = k + fit.phaseAt(k.toDouble())
        val m1 = meanLow(env, tm, t + 0.05, t + 0.25) ?: return null
        val m2 = meanLow(env, tm, t + 0.30, t + 0.45) ?: return null
        val after = meanLow(env, tm, t + 0.58, t + 0.95) ?: return null
        val top = max(m1, m2)
        if (min(m1, m2) < 0.4 * top) return null
        if (after <= 0.35 * (m1 + m2) / 2) return false // 500 ms: an ordinary minute
        if (after < 0.4 * top) return null
        // a full second: the hour, if the next second's pulse is missing
        val next = k + 1 + fit.phaseAt(k + 1.0)
        val nextLevel = meanLow(env, tm, next + 0.05, next + 0.25) ?: return null
        return if (nextLevel <= 0.35 * m1) true else null
    }

    /** False only if the pulses clearly show this can't be second :00 (CHU leaves out second :29). */
    private fun chuGapsOk(tm: Timing, fit: TickFit, k: Int): Boolean {
        val env = toneEnv(WwvStation.CHU)
        fun pulse(s: Int): Pair<Double, Double>? {
            val t = s + fit.phaseAt(s.toDouble())
            val on = meanLow(env, tm, t + 0.05, t + 0.25) ?: return null
            val off = meanLow(env, tm, t + 0.6, t + 0.95) ?: return null
            return on to off
        }
        var present = 0
        var absent = 0
        for (gap in intArrayOf(k + 29, k - 31)) {
            val here = pulse(gap) ?: continue
            val around = (gap - 4 until gap).mapNotNull { pulse(it) }
            if (around.size < 2) continue
            val on = around.map { it.first }.sorted()[around.size / 2]
            val off = around.map { it.second }.sorted()[around.size / 2]
            if (on < 3 * off) continue // too weak to tell
            if (here.first > off + 0.5 * (on - off)) present++ else absent++
        }
        return !(present > 0 && absent == 0)
    }

    /** Every device second at which CHU's second :00 was heard, with whether it was the hour, best first. */
    private fun findChuMinutes(fit: TickFit, tm: Timing): List<Pair<Int, Boolean>> {
        val (first, last) = fullSeconds(tm)
        val env = toneEnv(WwvStation.CHU)
        val keys = ArrayList<Int>()
        val levels = ArrayList<Double>()
        for (k in first..last) {
            val t = k + fit.phaseAt(k.toDouble())
            // past the end of an ordinary 300 ms pulse, inside the 500 ms minute pulse
            val m = meanLow(env, tm, t + 0.36, t + 0.46) ?: continue
            keys += k
            levels += m
        }
        if (keys.size < 3) return emptyList()
        val floorLevel = max(levels.sorted()[levels.size / 2], 1e-12)
        val found = ArrayList<Triple<Double, Int, Boolean>>()
        for (i in levels.indices.sortedByDescending { levels[it] }) {
            val score = levels[i] / floorLevel
            if (score < 4) break
            val k = keys[i]
            val isHour = chuMarker(tm, fit, k) ?: continue
            if (!chuGapsOk(tm, fit, k)) continue
            found += Triple(score, k, isHour)
        }
        if (found.isEmpty()) return emptyList()
        val best = found.maxBy { it.first }.second
        return found.sortedByDescending { it.first }.filter { Math.floorMod(it.second - best, 60) == 0 }.map { it.second to it.third }
    }

    // ------------------------------------------------------------- helpers

    /** How tall the spike in [tickFold] is in [offFold] (same bins), each above its own median. */
    private fun clickRatio(tickFold: DoubleArray, offFold: DoubleArray): Double {
        var best = 0
        for (i in 1 until tickFold.size) if (tickFold[i] > tickFold[best]) best = i
        fun median(f: DoubleArray) = f.sortedArray()[f.size / 2]
        val on = tickFold[best] - median(tickFold)
        if (on <= 0) return 0.0
        // the click can be a bin or two either side
        var off = 0.0
        for (d in -2..2) off = max(off, offFold[Math.floorMod(best + d, offFold.size)])
        return max(0.0, off - median(offFold)) / on
    }

    private data class Line(val a: Double, val b: Double, val std: Double)

    /** Least-squares line y = a + b x, with the residual standard deviation. */
    private fun line(x: List<Double>, y: List<Double>): Line {
        val size = x.size
        if (size == 1) return Line(y[0], 0.0, 0.0)
        val mx = x.average()
        val my = y.average()
        var sxx = 0.0
        var sxy = 0.0
        for (i in 0 until size) {
            sxx += (x[i] - mx) * (x[i] - mx)
            sxy += (x[i] - mx) * (y[i] - my)
        }
        val b = if (sxx > 0) sxy / sxx else 0.0
        val a = my - b * mx
        var ss = 0.0
        for (i in 0 until size) {
            val r = y[i] - (a + b * x[i])
            ss += r * r
        }
        return Line(a, b, sqrt(ss / size))
    }

    /** Mean of a low-rate envelope over device time [t0, t1] (relative seconds), or null if not all heard. */
    private fun meanLow(env: ToneEnvelope, tm: Timing, t0: Double, t1: Double): Double? {
        // data[j] has its window centre at sample centreOf(j) = j*D + D-1 - (w-1)/2
        val d = env.decimate
        val w2 = (env.window - 1) / 2.0
        val s0 = (t0 - tm.a) / tm.b
        val s1 = (t1 - tm.a) / tm.b
        val j0 = ceil((s0 - (d - 1) + w2) / d).toInt()
        val j1 = floor((s1 - (d - 1) + w2) / d).toInt()
        if (j0 < 0 || j1 >= env.length || j1 < j0) return null
        // the boxcar needs a full window behind it
        if (env.centreOf(j0) < w2) return null
        var s = 0.0
        for (j in j0..j1) s += env.data[j]
        return s / (j1 - j0 + 1)
    }

    /** Peak of the full-rate tick envelope near device time [t]: (tick level, quiet level just after) or null. */
    private fun tickLevel(env: ToneEnvelope, tm: Timing, t: Double): Pair<Double, Double>? {
        val w2 = (env.window - 1) / 2.0
        fun idx(tt: Double) = ((tt - tm.a) / tm.b + w2).roundToInt()
        val a = idx(t - 0.002)
        val b = idx(t + 0.009)
        val q0 = idx(t + 0.015)
        val q1 = idx(t + 0.026)
        if (a < env.window || q1 >= env.length) return null
        var tickMax = 0.0
        var quiet = 0.0
        for (j in a..b) tickMax = max(tickMax, env.data[j].toDouble())
        for (j in q0..q1) quiet = max(quiet, env.data[j].toDouble())
        return tickMax to quiet
    }

    // ---------------------------------------------------- minute tone and BCD

    /** The 800 ms tone is one steady tone that then stops: steady through 50-750 ms, quiet at 850-950 ms. */
    private fun looksLikeMinuteTone(env: ToneEnvelope, tm: Timing, t: Double): Boolean {
        val parts = ArrayList<Double>()
        for ((x, y) in listOf(0.05 to 0.22, 0.22 to 0.39, 0.39 to 0.56, 0.56 to 0.75)) {
            parts += meanLow(env, tm, t + x, t + y) ?: return false
        }
        val after = meanLow(env, tm, t + 0.85, t + 0.95) ?: return false
        val top = parts.max()
        return parts.min() >= 0.4 * top && after <= 0.35 * parts.average()
    }

    /**
     * False only if the ticks clearly show this can't be second :00: WWV leaves out the ticks at :59
     * (just before the tone) and :29. Judged only when the neighbouring ticks stand out.
     */
    private fun missingTicksOk(fit: TickFit, tm: Timing, k: Int): Boolean {
        val env = tickEnv(fit.station)
        var present = 0
        var absent = 0
        for (gap in intArrayOf(k - 1, k + 29)) {
            val here = tickLevel(env, tm, gap + fit.phaseAt(gap.toDouble())) ?: continue
            val around = ArrayList<Pair<Double, Double>>()
            for (g in intArrayOf(gap - 3, gap - 2, gap + 2, gap + 3)) {
                if (g == k || g == k - 1) continue
                tickLevel(env, tm, g + fit.phaseAt(g.toDouble()))?.let { around += it }
            }
            if (around.size < 2) continue
            val tk = around.map { it.first }.sorted()[around.size / 2]
            val quiet = around.map { it.second }.sorted()[around.size / 2]
            if (tk < 3 * quiet) continue // too weak to tell
            if (here.first > quiet + 0.5 * (tk - quiet)) present++ else absent++
        }
        return !(present > 0 && absent == 0)
    }

    /** Every device second at which WWV's second :00 was heard, with whether it carried the hour tone, best first. */
    private fun findMinutes(fit: TickFit, tm: Timing): List<Pair<Int, Boolean>> {
        val (first, last) = fullSeconds(tm)
        val keys = ArrayList<Int>()
        val minute = ArrayList<Double>()
        val hourLevels = ArrayList<Double>()
        for (k in first..last) {
            val t = k + fit.phaseAt(k.toDouble())
            val m = meanLow(toneEnv(fit.station), tm, t + 0.03, t + 0.75) ?: continue
            val h = meanLow(hour, tm, t + 0.03, t + 0.75) ?: continue
            keys += k
            minute += m
            hourLevels += h
        }
        if (keys.size < 3) return emptyList()
        val found = ArrayList<Triple<Double, Int, Boolean>>()
        for ((levels, isHour, env) in listOf(Triple(minute, false, toneEnv(fit.station)), Triple(hourLevels, true, hour))) {
            val floorLevel = max(levels.sorted()[levels.size / 2], 1e-12)
            for (i in levels.indices.sortedByDescending { levels[it] }) {
                val score = levels[i] / floorLevel
                if (score < 4) break
                val k = keys[i]
                val t = k + fit.phaseAt(k.toDouble())
                if (!looksLikeMinuteTone(env, tm, t)) continue
                if (!missingTicksOk(fit, tm, k)) continue
                found += Triple(score, k, isHour)
            }
        }
        if (found.isEmpty()) return emptyList()
        found.sortByDescending { it.first }
        val best = found.first().second
        return found.filter { Math.floorMod(it.second - best, 60) == 0 }.map { it.second to it.third }
    }

    /** The 60 time code symbols ('0', '1', 'P', or null if unreadable), or null if the minute isn't all in. */
    private fun bcdSymbols(fit: TickFit, tm: Timing, k0: Int): Array<Char?>? {
        val out = arrayOfNulls<Char>(60)
        for (s in 0 until 60) {
            val k = k0 + s
            val t = k + fit.phaseAt(k.toDouble())
            val hi = meanLow(bcd, tm, t + 0.05, t + 0.17)
            val lo = meanLow(bcd, tm, t + 0.86, t + 0.96)
            val b1 = meanLow(bcd, tm, t + 0.26, t + 0.44)
            val b2 = meanLow(bcd, tm, t + 0.56, t + 0.74)
            if (hi == null || lo == null || b1 == null || b2 == null) return null
            if (hi <= lo * 1.4) continue // no clear pulse this second
            val mid = (hi + lo) / 2
            out[s] = if (b1 > mid && b2 > mid) {
                'P'
            } else if (b1 > mid) {
                '1'
            } else {
                '0'
            }
        }
        return out
    }

    // ---------------------------------------------------------------- results

    /** Quick tick strength of everything heard so far, for a meter or choosing a band. */
    fun quickSnr(station: WwvStation = WwvStation.WWV): Double {
        val tm = timing()
        val (first, last) = fullSeconds(tm)
        if (last - first + 1 < 3) return 0.0
        if (station == WwvStation.CHU) return edge(fold(tickEnv(station), tm, first, last, emptySet(), amplitude = true)).second
        val f = fold(tickEnv(station), tm, first, last, emptySet())
        val off = fold(click, tm, first, last, emptySet())
        return if (clickRatio(f, off) > MAX_CLICK_RATIO) 0.0 else peak(f).second
    }

    /** Works out the device clock error from everything heard so far, looking for [family]'s signal. */
    fun analyse(family: WwvFamily, grid: String = "", extraDelayS: Double = 0.0): WwvResult = when (family) {
        WwvFamily.NIST -> analyse(grid, extraDelayS)
        WwvFamily.CHU -> analyseChu(grid, extraDelayS)
        WwvFamily.ANY -> analyseChu(grid, extraDelayS).takeIf { it.ok } ?: analyse(grid, extraDelayS)
    }

    /**
     * Works out the device clock error from WWV or WWVH. [grid] is the listener's Maidenhead square
     * (for the path delay; blank for none) and [extraDelayS] the radio + sound card delay.
     */
    fun analyse(grid: String = "", extraDelayS: Double = 0.0, useBcd: Boolean = true): WwvResult {
        val res = WwvResult()
        res.secondsHeard = secondsHeard
        if (n < (CHUNK_SECONDS + 2) * fs) {
            res.reason = "need at least ${CHUNK_SECONDS + 2} s of audio"
            return res
        }
        val tm = timing()
        val wwv = fitTicks(WwvStation.WWV, tm)
        val wwvh = fitTicks(WwvStation.WWVH, tm)
        res.wwv = wwv
        res.wwvh = wwvh
        // Prefer WWV. Each station's ticks leak into the other's detector at about a tenth of their
        // strength, so WWV only counts as heard if its ticks are at least a quarter as strong as WWVH's.
        val useWwv = if (wwv.ok) (!wwvh.ok || wwv.snr * 4 >= wwvh.snr) else !wwvh.ok
        val fit = if (useWwv) wwv else wwvh
        res.station = fit.station
        res.snr = fit.snr
        val silent = levelDbfs < SILENT_DBFS
        if (!fit.ok || silent) {
            res.reason = when {
                silent -> "almost no audio (${levelDbfs.roundToInt()} dBFS): check the audio cable and the radio's volume"
                fit.snr >= MIN_TICK_SNR && fit.clicks -> "that spike is a click, not a WWV tick (a sound card picking up interference?)"
                fit.snr >= MIN_TICK_SNR && fit.longTone -> "that's a long tone, not a WWV tick (CHU?)"
                fit.snr < MIN_TICK_SNR -> "ticks too weak (strength ${f1(fit.snr)}, need ${MIN_TICK_SNR.roundToInt()})"
                else -> "ticks unsteady (${f1(fit.spreadMs)} ms spread)"
            }
            return res
        }
        res.spreadMs = fit.spreadMs
        val lag = setLag(res, grid, fit.station) + extraDelayS

        // The tick heard in device second k arrived at device time k + phase(k). It left the station on
        // a whole UTC second S and took `lag` to arrive, so the device read (S + lag + error) then:
        // error = k + phase(k) - lag - S.
        val tEnd = tm.a + tm.b * (n - 1)
        val phaseEnd = fit.phaseAt(tEnd)
        res.fractionErrorS = wrap(phaseEnd - lag, 1.0)
        res.clockErrorS = res.fractionErrorS
        res.check = WwvCheck.FRACTION

        var minutes = findMinutes(fit, tm)
        // Read the time code after each minute heard. Markers in the wrong place mean the tone was taken
        // at the wrong second, so that minute is not trusted at all.
        val frames = ArrayList<Pair<Int, WwvBcd>>()
        if (useBcd && minutes.isNotEmpty()) {
            val suspect = HashSet<Int>()
            for (k in minutes.map { it.first }.sorted()) {
                val sym = bcdSymbols(fit, tm, k) ?: continue // the whole minute isn't in yet
                if (markersMisplaced(sym)) {
                    suspect += k
                    continue
                }
                decodeBcd(sym)?.let { frames += k to it }
            }
            if (suspect.isNotEmpty()) {
                res.minuteSuspect = true
                minutes = minutes.filter { it.first !in suspect }
            }
        }
        if (minutes.isNotEmpty()) {
            val originS = originUs!! / 1_000_000L

            // The error implied by second :00 heard at device second k: the minute tone alone pins it to
            // the nearest minute; a time code frame read there names the minute.
            fun fromTone(k: Int): Double {
                val phase0 = fit.phaseAt(k.toDouble())
                val mod = Math.floorMod(Math.floorMod(originS, 60L) + k, 60L)
                return wrap(mod + phase0 - lag, 60.0) + (phaseEnd - phase0)
            }
            fun fromCode(k: Int, code: WwvBcd): Double {
                val phase0 = fit.phaseAt(k.toDouble())
                return (originS - code.utcEpochSeconds + k) + phase0 - lag + (phaseEnd - phase0)
            }
            res.minuteFound = true
            res.hourTone = minutes.any { it.second }
            res.clockErrorS = fromTone(minutes.first().first)
            res.check = WwvCheck.SECONDS
            // The time code has no parity: one misread bit names another minute, hour or year. Trust it
            // when it agrees with the minute tone (the clock is within 30 s), or when two frames agree.
            val implied = frames.map { (k, code) -> Triple(k, code, fromCode(k, code)) }
            val agreeing = implied.firstOrNull { abs(it.third - res.clockErrorS) < 0.5 }
                ?: implied.firstOrNull { f -> implied.any { g -> g !== f && abs(g.third - f.third) < 0.5 } }
            if (agreeing != null) {
                res.bcd = agreeing.second
                res.clockErrorS = agreeing.third
                res.check = WwvCheck.DATE
            } else if (implied.isNotEmpty()) {
                res.bcdUnconfirmed = true
            }
        }
        res.ok = true
        return res
    }

    /** Works out the device clock error from CHU. Whole seconds come from its minute pulse (no time code read). */
    fun analyseChu(grid: String = "", extraDelayS: Double = 0.0): WwvResult {
        val res = WwvResult()
        res.secondsHeard = secondsHeard
        res.station = WwvStation.CHU
        if (n < (CHUNK_SECONDS + 2) * fs) {
            res.reason = "need at least ${CHUNK_SECONDS + 2} s of audio"
            return res
        }
        val tm = timing()
        val fit = fitChu(tm)
        res.chu = fit
        res.snr = fit.snr
        val silent = levelDbfs < SILENT_DBFS
        if (!fit.ok || silent) {
            res.reason = when {
                silent -> "almost no audio (${levelDbfs.roundToInt()} dBFS): check the audio cable and the radio's volume"
                fit.snr < MIN_TICK_SNR -> "pulses too weak (strength ${f1(fit.snr)}, need ${MIN_TICK_SNR.roundToInt()})"
                !fit.longTone -> "those are short ticks, not CHU's pulses (WWV?)"
                else -> "pulses unsteady (${f1(fit.spreadMs)} ms spread)"
            }
            return res
        }
        res.spreadMs = fit.spreadMs
        val lag = setLag(res, grid, WwvStation.CHU) + extraDelayS
        val tEnd = tm.a + tm.b * (n - 1)
        val phaseEnd = fit.phaseAt(tEnd)
        res.fractionErrorS = wrap(phaseEnd - lag, 1.0)
        res.clockErrorS = res.fractionErrorS
        res.check = WwvCheck.FRACTION
        val minutes = findChuMinutes(fit, tm)
        if (minutes.isNotEmpty()) {
            val k0 = minutes.first().first
            res.minuteFound = true
            res.hourTone = minutes.any { it.second }
            val originS = originUs!! / 1_000_000L
            val phase0 = fit.phaseAt(k0.toDouble())
            val drift = phaseEnd - phase0
            val mod = Math.floorMod(Math.floorMod(originS, 60L) + k0, 60L)
            res.clockErrorS = wrap(mod + phase0 - lag, 60.0) + drift
            res.check = WwvCheck.SECONDS
        }
        res.ok = true
        return res
    }

    private fun setLag(res: WwvResult, grid: String, station: WwvStation): Double {
        val path = if (grid.isBlank()) 0.0 else WwvSignal.pathDelaySeconds(grid, station)
        res.pathDelayS = path
        return path
    }

    companion object {
        /** Tick strength (signal-to-noise of the folded tick) needed to trust it. Noise alone scores about 4-5. */
        const val MIN_TICK_SNR = 8.0

        /**
         * A "tick" nearly as loud at this frequency (one WWV never uses) as at the tick frequency is a
         * click: a USB sound card picking up its own serial traffic, say. A real 5 ms tone leaks about
         * 2% here (real recordings 0.00-0.06); clicks on a DigiRig measured 0.19-0.38.
         */
        const val CLICK_CHECK_HZ = 1700.0
        const val MAX_CLICK_RATIO = 0.12

        /** Below this input level there is no audio to speak of. */
        const val SILENT_DBFS = -65.0

        /** Fold chunks that disagree by more than this are left out. */
        const val MAX_SPREAD_MS = 4.0
        const val CHUNK_SECONDS = 10
        private const val FOLD_BINS = 1000 // 1 ms bins across the second
        private const val LOW_RATE = 200 // tone / BCD envelopes are kept at 5 ms steps

        /** Bins averaged either side of CHU's leading edge (shorter than its 10 ms ticks). */
        private const val EDGE_SPAN = 8

        private fun f1(v: Double) = String.format(java.util.Locale.US, "%.1f", v)

        fun wrap(v: Double, period: Double): Double = (v + period / 2).mod(period) - period / 2

        /** The position markers clearly sit somewhere other than where this minute tone puts them. */
        internal fun markersMisplaced(sym: Array<Char?>): Boolean {
            fun at(shift: Int) = WwvSignal.MARKER_SECONDS.count { sym[Math.floorMod(it + shift, 60)] == 'P' }
            if (at(0) > 1) return false
            for (sh in -30 until 30) if (sh != 0 && at(sh) >= 4) return true
            return false
        }

        internal fun decodeBcd(sym: Array<Char?>): WwvBcd? {
            if (WwvSignal.MARKER_SECONDS.count { sym[it] == 'P' } < 5) return null
            val v = HashMap<String, Int>()
            for ((name, bits) in WwvSignal.BCD_FIELDS) {
                var total = 0
                for ((sec, weight) in bits) {
                    val s = sym[sec]
                    if (s == null || s == 'P') return null
                    if (s == '1') total += weight
                }
                v[name] = total
            }
            val minutes = v.getValue("minutes")
            val hours = v.getValue("hours")
            val day = v.getValue("day")
            val yearUnits = v.getValue("yearUnits")
            val yearTens = v.getValue("yearTens")
            if (minutes > 59 || hours > 23 || day < 1 || day > 366) return null
            if (yearUnits > 9 || yearTens > 90) return null
            return WwvBcd(year = 2000 + yearTens + yearUnits, dayOfYear = day, hour = hours, minute = minutes)
        }
    }
}
