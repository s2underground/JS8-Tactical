package com.js8call.example.wwv

import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WwvSyncTest {

    private fun result(
        errorS: Double,
        check: WwvCheck = WwvCheck.SECONDS,
        spreadMs: Double = 0.5,
        chunks: Int = 5,
        station: WwvStation = WwvStation.WWV
    ) = WwvResult().apply {
        ok = true
        clockErrorS = errorS
        this.check = check
        minuteFound = check != WwvCheck.FRACTION
        this.spreadMs = spreadMs
        this.station = station
        val fit = TickFit(station).apply {
            chunksUsed = chunks
            this.spreadMs = spreadMs
        }
        when (station) {
            WwvStation.WWV -> wwv = fit
            WwvStation.WWVH -> wwvh = fit
            WwvStation.CHU -> chu = fit
        }
    }

    @Test
    fun offsetIsTheCorrectionInMs() {
        assertEquals(-1_234L, WwvSync.offsetMs(result(1.234))) // clock fast: subtract
        assertEquals(870L, WwvSync.offsetMs(result(-0.87)))
    }

    @Test
    fun smallErrorFromTheMinuteToneIsGoodEnoughAfterTwentyFiveSeconds() {
        assertFalse(WwvSync.goodEnough(result(0.4), 20.0))
        assertTrue(WwvSync.goodEnough(result(0.4), 30.0))
    }

    @Test
    fun bigErrorWaitsForTheTimeCode() {
        assertFalse(WwvSync.goodEnough(result(12.0), 60.0))
        assertTrue(WwvSync.goodEnough(result(12.0, WwvCheck.DATE), 60.0))
    }

    @Test
    fun unsteadyOrTooFewChunksKeepListening() {
        assertFalse(WwvSync.goodEnough(result(0.4, spreadMs = 3.0), 60.0))
        assertFalse(WwvSync.goodEnough(result(0.4, chunks = 2), 60.0))
        assertFalse(WwvSync.goodEnough(result(0.4, WwvCheck.FRACTION), 60.0))
    }

    @Test
    fun fractionOnlyCantSetTheClock() {
        assertFalse(WwvSync.usable(result(0.2, WwvCheck.FRACTION)))
        assertTrue(WwvSync.usable(result(0.2)))
        assertFalse(WwvSync.usable(null))
    }

    @Test
    fun concernsAndApplyAnyway() {
        val big = WwvSync.concerns(result(12.0), 0, gridKnown = true)
        assertTrue(WwvSync.Concern.MINUTE_UNCONFIRMED in big)
        assertTrue(WwvSync.Concern.LARGE_CHANGE in big)
        assertTrue(WwvSync.needsCare(big))
        val confirmed = WwvSync.concerns(result(12.0, WwvCheck.DATE), 0, gridKnown = true)
        assertEquals(listOf(WwvSync.Concern.LARGE_CHANGE), confirmed)
        assertFalse(WwvSync.needsCare(confirmed))
        val clean = WwvSync.concerns(result(0.3), -250, gridKnown = false)
        assertEquals(listOf(WwvSync.Concern.NO_GRID), clean)
        assertFalse(WwvSync.needsCare(clean))
        assertTrue(WwvSync.Concern.UNSTEADY in WwvSync.concerns(result(0.3, spreadMs = 2.5), 0, true))
    }

    @Test
    fun giveUpOnlyWhenNothingIsHeardForAMinute() {
        assertFalse(WwvSync.giveUp(30.0, 2.0))
        assertTrue(WwvSync.giveUp(61.0, 4.0))
        assertFalse(WwvSync.giveUp(90.0, 12.0))
    }

    @Test
    fun frequencyLabelsAndOffer() {
        assertEquals("10 MHz", WwvFormat.mhz(10_000_000))
        assertEquals("7.850 MHz", WwvFormat.mhz(7_850_000))
        assertEquals("2.500 MHz", WwvFormat.mhz(2_500_000))
        val day = WwvFormat.offered(15)
        assertEquals(10_000_000L, day.first())
        assertEquals(9, day.size)
        assertEquals(5_000_000L, WwvFormat.offered(5).first())
    }

    @Test
    fun syncStateHoldsSendsUntilTheRadioIsBack() {
        val listening = WwvSyncState(WwvSyncState.Phase.LISTENING, 10_000_000, WwvFamily.NIST, 7_078_000)
        assertTrue(listening.holdsTx)
        val done = listening.copy(phase = WwvSyncState.Phase.DONE, restoring = true)
        assertTrue(done.holdsTx)
        assertFalse(done.copy(restoring = false).holdsTx)
        assertTrue(done.copy(restoring = false, restoreFailed = true).holdsTx)
        // Tuned by hand: held until the operator closes the sync.
        assertTrue(WwvSyncState(WwvSyncState.Phase.DONE, 0, WwvFamily.ANY, 7_078_000).holdsTx)
        // The radio never moved.
        assertFalse(listening.copy(phase = WwvSyncState.Phase.FAILED, tuneFailed = true).holdsTx)
    }

    // ------------------------------------------------------------ listener

    private class Collector : WwvListener.Listener {
        val done = CountDownLatch(1)
        var result: WwvResult? = null
        var failure: String? = null
        var progressCalls = 0

        override fun onProgress(progress: WwvListener.Progress) {
            progressCalls++
        }

        override fun onFinished(result: WwvResult?, failure: String?) {
            this.result = result
            this.failure = failure
            done.countDown()
        }
    }

    private val start = ZonedDateTime.of(2026, 12, 17, 14, 23, 37, 250_000_000, ZoneOffset.UTC).toInstant().toEpochMilli() * 1000

    private fun feed(listener: WwvListener, sim: WwvSimulator, seconds: Int) {
        val block = sim.sampleRate / 10
        var n = 0L
        while (n < seconds * sim.sampleRate.toLong()) {
            val f = sim.generate(n, block)
            val pcm = ShortArray(block) { (f[it] * 8000).toInt().coerceIn(-32768, 32767).toShort() }
            listener.offer(pcm, block, sim.sampleRate, sim.wallUsOfSample(n))
            n += block
        }
    }

    @Test
    fun listenerStopsEarlyOnACleanSignalWithTheRightAnswer() {
        val c = Collector()
        val l = WwvListener(WwvFamily.NIST, "", c, clock = { 0L }, queueChunks = 5_000)
        l.start()
        feed(l, WwvSimulator(sampleRate = 8000, startWallUs = start, clockErrorS = 0.61), 150)
        assertTrue(c.done.await(60, TimeUnit.SECONDS))
        val r = c.result
        assertNull(c.failure)
        assertNotNull(r)
        assertTrue(r!!.reason, r.ok)
        assertEquals(0.61, r.clockErrorS, 0.003)
        assertTrue("stopped at ${r.secondsHeard} s", r.secondsHeard < 100)
        assertTrue(c.progressCalls > 5)
        assertEquals(0, l.droppedChunks)
    }

    @Test
    fun listenerFindsChuWhenAskedForAny() {
        val c = Collector()
        val l = WwvListener(WwvFamily.ANY, "", c, clock = { 0L }, queueChunks = 5_000)
        l.start()
        feed(
            l,
            WwvSimulator(sampleRate = 8000, startWallUs = start, clockErrorS = -0.35, wwvAmp = 0.0, chuAmp = 1.0, chuPathDelayS = 0.0),
            150
        )
        assertTrue(c.done.await(60, TimeUnit.SECONDS))
        assertEquals(WwvStation.CHU, c.result!!.station)
        assertEquals(-0.35, c.result!!.clockErrorS, 0.003)
    }

    @Test
    fun listenerStoppedByHandWithUseNowFinishesWithWhatItHeard() {
        val c = Collector()
        val l = WwvListener(WwvFamily.NIST, "", c, clock = { 0L }, queueChunks = 5_000)
        l.start()
        feed(l, WwvSimulator(sampleRate = 8000, startWallUs = start, clockErrorS = 0.2), 15)
        Thread.sleep(1_500)
        l.stop(useWhatWasHeard = true)
        assertTrue(c.done.await(20, TimeUnit.SECONDS))
        assertNotNull(c.result)
    }

    @Test
    fun abandonedListenerSaysNothing() {
        val c = Collector()
        val l = WwvListener(WwvFamily.NIST, "", c, clock = { 0L }, queueChunks = 5_000)
        l.start()
        feed(l, WwvSimulator(sampleRate = 8000, startWallUs = start), 5)
        l.stop(useWhatWasHeard = false)
        assertFalse(c.done.await(2, TimeUnit.SECONDS))
    }

    @Test
    fun aChangedSampleRateFails() {
        val c = Collector()
        val l = WwvListener(WwvFamily.NIST, "", c, clock = { 0L }, queueChunks = 5_000)
        l.start()
        l.offer(ShortArray(800), 800, 8000, start)
        l.offer(ShortArray(1200), 1200, 12000, start + 100_000)
        assertTrue(c.done.await(10, TimeUnit.SECONDS))
        assertNotNull(c.failure)
    }

    @Test
    fun noAudioFails() {
        val c = Collector()
        val now = java.util.concurrent.atomic.AtomicLong(0L)
        val l = WwvListener(WwvFamily.NIST, "", c, clock = { now.get() }, queueChunks = 10)
        l.start()
        Thread.sleep(500) // the listener has started counting from 0
        now.set(11_000L)
        assertTrue(c.done.await(10, TimeUnit.SECONDS))
        assertNotNull(c.failure)
    }
}
