package com.js8call.example.service

import androidx.test.core.app.ApplicationProvider
import com.js8call.sdr.SdrReceiver
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A retune and a stop at the same moment: the dongle's native session is never freed under the tune (audit S3). */
@RunWith(RobolectricTestRunner::class)
class SdrSessionTest {
    private class FakeReceiver(private val tuneEntered: CountDownLatch? = null, private val tuneRelease: CountDownLatch? = null) :
        SdrReceiver {
        val tuning = AtomicBoolean(false)
        val closedWhileTuning = AtomicBoolean(false)
        val closes = AtomicInteger(0)
        val tunes = AtomicInteger(0)

        override fun describe() = "fake"

        override fun tune(dialHz: Long, directSampling: Int, ppm: Int, gainTenthsDb: Int): Int {
            tuning.set(true)
            tuneEntered?.countDown()
            tuneRelease?.await(5, TimeUnit.SECONDS)
            tunes.incrementAndGet()
            tuning.set(false)
            return 0
        }

        override fun run(listener: SdrReceiver.AudioListener): Int = 0

        override fun cancel() = Unit

        override fun close() {
            if (tuning.get()) closedWhileTuning.set(true)
            closes.incrementAndGet()
        }
    }

    private val noListener = object : SdrSession.Listener {
        override fun onRxAudio(samples: ShortArray, count: Int, sampleRateHz: Int) = Unit
        override fun onLost(message: String) = Unit
    }

    private fun session() = SdrSession(ApplicationProvider.getApplicationContext(), SdrSession.Kind.RTL_SDR, noListener)

    @Test
    fun stopWaitsForATuneInProgressBeforeClosing() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val rx = FakeReceiver(entered, release)
        val s = session().apply { adoptForTest(rx) }

        val tuner = Thread { s.tune(7_078_000L, SdrSession.Settings()) }.apply { start() }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val stopper = Thread { s.stop() }.apply { start() }
        stopper.join(300)
        // stop() is waiting on the tune: nothing freed yet
        assertEquals(0, rx.closes.get())
        release.countDown()
        tuner.join(5_000)
        stopper.join(5_000)
        assertEquals(1, rx.closes.get())
        assertFalse(rx.closedWhileTuning.get())
    }

    @Test
    fun aTuneAfterStopFindsNoReceiver() {
        val rx = FakeReceiver()
        val s = session().apply { adoptForTest(rx) }
        s.stop()
        assertFalse(s.tune(14_078_000L, SdrSession.Settings()))
        assertEquals(0, rx.tunes.get())
    }

    @Test
    fun manyRacingTunesAndAStopNeverCloseUnderATune() {
        repeat(200) {
            val rx = FakeReceiver()
            val s = session().apply { adoptForTest(rx) }
            val tuners = List(4) { i -> Thread { repeat(5) { s.tune(7_000_000L + i, SdrSession.Settings()) } } }
            tuners.forEach { it.start() }
            s.stop()
            tuners.forEach { it.join(5_000) }
            assertFalse(rx.closedWhileTuning.get())
            assertEquals(1, rx.closes.get())
        }
    }
}
