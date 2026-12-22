package com.js8call.example.wwv

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Clock correction from the HF time stations (issue #141): the rules for when a measurement is
 * finished and what the operator should know before applying it. Plain Kotlin, so it can be tested;
 * the listening runs in [WwvListener], the radio side in JS8EngineService, the screen is
 * WwvTimeSyncDialog. The decoder is adapted from doodlecomms' GPS UTC Clock + WWV Decoder.
 */
object WwvSync {
    /** Analyse this often while listening. */
    const val ANALYSE_EVERY_S = 2.0

    /** Stop listening after this long (two full minutes of time code, with margin). */
    const val MAX_LISTEN_S = 150.0

    /** Give up early if after this long the ticks are still this weak: nothing to hear. */
    const val GIVE_UP_AFTER_S = 60.0
    const val GIVE_UP_SNR = 6.0

    /** No audio for this long: the input stopped. */
    const val NO_AUDIO_S = 10.0

    /**
     * Whole seconds from the minute marker alone are only trusted this far: beyond, the clock could
     * be a whole minute out, so keep listening for the time code.
     */
    const val SECONDS_ONLY_MAX_S = 2.0

    /** Ticks steadier than this (ms between 10 s chunks) count as a clean measurement. */
    const val STEADY_SPREAD_MS = 2.0

    /** A change of the correction larger than this gets a note before it is applied (as for GPS). */
    const val LARGE_CHANGE_MS = 3_000L

    /** Seconds to let the radio settle after it was retuned before listening. */
    const val SETTLE_S = 1.5

    enum class Concern {
        /** Whole seconds come from the minute marker alone and the error is over 2 s: could be a minute out. */
        MINUTE_UNCONFIRMED,

        /** The ticks wandered between chunks more than a clean signal does. */
        UNSTEADY,

        /** The time code was read but disagreed with the minute tone, so it wasn't used. */
        TIME_CODE_UNCONFIRMED,

        /** No grid square in Settings: the signal's travel time (a few to ~25 ms) isn't allowed for. */
        NO_GRID,

        /** Changes the correction by more than 3 s. */
        LARGE_CHANGE
    }

    /** Clean enough to stop listening early. */
    fun goodEnough(r: WwvResult, listenedS: Double): Boolean {
        if (listenedS < 25 || !r.ok || !r.minuteFound) return false
        val fit = r.fit ?: return false
        if (fit.chunksUsed < 3 || fit.spreadMs > STEADY_SPREAD_MS) return false
        // The ticks give the fraction to about a millisecond and the minute marker the whole seconds, so
        // a small error needs nothing more; a bigger one waits for the time code to confirm the minute.
        if (r.check == WwvCheck.DATE) return true
        return r.check == WwvCheck.SECONDS && abs(r.clockErrorS) <= SECONDS_ONLY_MAX_S
    }

    /** Nothing worth waiting for. */
    fun giveUp(listenedS: Double, tickSnr: Double) = listenedS >= GIVE_UP_AFTER_S && tickSnr < GIVE_UP_SNR

    /** A result that can set the clock: the whole seconds are known. */
    fun usable(r: WwvResult?) = r != null && r.ok && r.check != WwvCheck.FRACTION

    /** Add this to the device clock to get UTC (the app's time drift), in ms. */
    fun offsetMs(r: WwvResult): Long = (-r.clockErrorS * 1000).roundToLong()

    fun concerns(r: WwvResult, currentDriftMs: Long, gridKnown: Boolean): List<Concern> = buildList {
        if (r.check == WwvCheck.SECONDS && abs(r.clockErrorS) > SECONDS_ONLY_MAX_S) add(Concern.MINUTE_UNCONFIRMED)
        if (!(r.spreadMs <= STEADY_SPREAD_MS)) add(Concern.UNSTEADY)
        if (r.bcdUnconfirmed && r.check != WwvCheck.DATE) add(Concern.TIME_CODE_UNCONFIRMED)
        if (!gridKnown) add(Concern.NO_GRID)
        if (abs(offsetMs(r) - currentDriftMs) > LARGE_CHANGE_MS) add(Concern.LARGE_CHANGE)
    }

    /** Concerns that make the apply button read "Apply anyway". */
    fun needsCare(concerns: List<Concern>) = concerns.any { it == Concern.MINUTE_UNCONFIRMED || it == Concern.UNSTEADY }
}

/**
 * Listens for a time station on its own thread: takes copies of the receiver audio (any thread),
 * feeds the decoder, analyses every couple of seconds and decides when to stop. All decoder work
 * happens on the worker thread. [clock] is the device's elapsed-time clock in ms (for tests).
 */
class WwvListener(
    private val family: WwvFamily,
    private val grid: String,
    private val listener: Listener,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
    private val maxListenS: Double = WwvSync.MAX_LISTEN_S,
    queueChunks: Int = QUEUE_CHUNKS
) {
    interface Listener {
        /** Progress, every couple of seconds (worker thread). */
        fun onProgress(progress: Progress)

        /** Finished: a result (maybe not ok) or a failure reason (worker thread). Called once. */
        fun onFinished(result: WwvResult?, failure: String?)
    }

    data class Progress(val secondsHeard: Double, val levelDbfs: Double, val tickSnr: Double, val result: WwvResult?)

    private class Chunk(val samples: FloatArray, val rate: Int, val wallUs: Long)

    private val queue = LinkedBlockingQueue<Chunk>(queueChunks)

    @Volatile private var running = false

    @Volatile private var stopRequest: Boolean? = null // true: use what's heard; false: abandon
    private var thread: Thread? = null

    /** Audio isn't taken before this (elapsed ms), so the radio settles after a retune. */
    @Volatile var ignoreUntilMs = 0L

    @Volatile var droppedChunks = 0
        private set

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "WwvListener").apply {
            isDaemon = true
            start()
        }
    }

    /** A copy of [count] mono samples whose first was taken at device wall-clock [firstSampleWallUs] (µs). */
    fun offer(samples: ShortArray, count: Int, sampleRateHz: Int, firstSampleWallUs: Long) {
        if (!running || count <= 0 || sampleRateHz <= 0) return
        if (clock() < ignoreUntilMs) return
        val copy = FloatArray(count) { samples[it] / 32768f }
        if (!queue.offer(Chunk(copy, sampleRateHz, firstSampleWallUs))) droppedChunks++
    }

    /** Stop now: [useWhatWasHeard] finishes with the latest result, otherwise abandons (no callback). */
    fun stop(useWhatWasHeard: Boolean) {
        stopRequest = useWhatWasHeard
        thread?.interrupt()
    }

    private fun loop() {
        var decoder: WwvDecoder? = null
        var rate = 0
        var lastAnalysedS = 0.0
        var last: WwvResult? = null
        var lastAudioMs = clock()
        var failure: String? = null
        try {
            while (running) {
                if (stopRequest != null) break
                val chunk = try {
                    queue.poll(200, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    null
                }
                val now = clock()
                if (chunk == null) {
                    if (stopRequest == null && now >= ignoreUntilMs && now - lastAudioMs > WwvSync.NO_AUDIO_S * 1000) {
                        failure = "No audio is arriving from the radio."
                        break
                    }
                    continue
                }
                lastAudioMs = now
                if (decoder == null) {
                    rate = chunk.rate
                    decoder = WwvDecoder(rate)
                } else if (chunk.rate != rate) {
                    failure = "The audio input changed while listening."
                    break
                }
                decoder.add(chunk.samples, chunk.wallUs)
                val heard = decoder.secondsHeard
                if (heard - lastAnalysedS < WwvSync.ANALYSE_EVERY_S && !decoder.full) continue
                lastAnalysedS = heard
                val r = decoder.analyse(family, grid)
                last = r
                val snr = tickSnr(decoder, r)
                listener.onProgress(Progress(heard, decoder.levelDbfs, snr, r))
                if (WwvSync.goodEnough(r, heard) || heard >= maxListenS || decoder.full) break
                if (WwvSync.giveUp(heard, snr)) break
            }
        } finally {
            val abandoned = stopRequest == false
            running = false
            queue.clear()
            if (!abandoned) {
                if (failure != null) {
                    listener.onFinished(null, failure)
                } else {
                    // A stop asked for after new audio came in: analyse once more with everything heard.
                    val final = if (decoder != null && decoder.secondsHeard > lastAnalysedS) decoder.analyse(family, grid) else last
                    listener.onFinished(final, if (final == null) "Not enough audio was heard." else null)
                }
            }
        }
    }

    /** The meter's tick strength: the station the result chose, clicks counting for nothing. */
    private fun tickSnr(decoder: WwvDecoder, r: WwvResult): Double {
        fun real(f: TickFit?) = if (f == null || f.clicks) 0.0 else f.snr
        return when {
            r.chu != null && (r.ok || family == WwvFamily.CHU) -> real(r.chu)

            r.wwv != null || r.wwvh != null -> max(real(r.wwv), real(r.wwvh)).let {
                if (family ==
                    WwvFamily.ANY
                ) {
                    max(it, real(r.chu))
                } else {
                    it
                }
            }

            else -> max(decoder.quickSnr(WwvStation.WWV), decoder.quickSnr(WwvStation.WWVH))
        }
    }

    companion object {
        /** Up to ~20 s of 100 ms buffers waiting for the worker. */
        private const val QUEUE_CHUNKS = 400
    }
}

/** Display helpers for the sync screen and messages. */
object WwvFormat {
    /** "10 MHz", "7.850 MHz", "7.078 MHz" (whole MHz without decimals, else three). */
    fun mhz(hz: Long): String {
        val mhz = hz / 1e6
        return if (hz % 1_000_000L ==
            0L
        ) {
            String.format(java.util.Locale.US, "%.0f MHz", mhz)
        } else {
            String.format(java.util.Locale.US, "%.3f MHz", mhz)
        }
    }

    /** Frequencies offered for an app-tuned sync: WWV's best-first for the hour, then CHU's. */
    fun offered(utcHour: Int): List<Long> = WwvSignal.wwvFrequenciesBestFirst(utcHour) + WwvSignal.CHU_FREQUENCIES_HZ.toList()
}
