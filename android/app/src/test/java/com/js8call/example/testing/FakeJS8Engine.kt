package com.js8call.example.testing

import com.js8call.core.JS8Engine
import java.util.concurrent.CopyOnWriteArrayList
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/**
 * Stands in for the native JS8 engine so the real engine service runs on the JVM. It accepts
 * audio and transmit requests, records what would have gone on air, and hands the test the
 * service's callback so the test can report decodes as if the engine had heard them.
 *
 * Use with `@Config(instrumentedPackages = ["com.js8call.core"], shadows = [ShadowJS8Native::class, FakeJS8Engine::class])`.
 */
@Implements(JS8Engine::class)
class FakeJS8Engine {
    data class Sent(
        val text: String,
        val myCall: String,
        val myGrid: String,
        val selectedCall: String,
        val submode: Int,
        val audioHz: Double
    )

    companion object {
        @Volatile var handler: JS8Engine.CallbackHandler? = null

        @Volatile var running = false

        @Volatile var frequencyHz = 0L
        val sent = CopyOnWriteArrayList<Sent>()

        /**
         * When the last transmission started (app clock), or -1. Each one lasts [TX_MS]: audio
         * starts [AUDIO_AFTER_MS] in and stops [AUDIO_AFTER_MS] before the end, as a real
         * engine's would around its slot.
         */
        @Volatile var txStartMs = -1L
        const val TX_MS = 2_000L
        const val AUDIO_AFTER_MS = 300L
        private fun txElapsed() = if (txStartMs < 0) -1L else android.os.SystemClock.uptimeMillis() - txStartMs

        /**
         * While set, stopping the engine waits on it (up to a minute), as stopping AAudio on a USB
         * sound card that went away can.
         */
        @Volatile var stopHang: java.util.concurrent.CountDownLatch? = null

        fun reset() {
            stopHang?.countDown()
            stopHang = null
            handler = null
            running = false
            frequencyHz = 0L
            sent.clear()
            txStartMs = -1L
            driftMs = 0L
        }

        /** Reports [text] as decoded, as the native engine would from its decoder thread. */
        fun decode(text: String, snr: Int = -10, audioHz: Float = 1500f, mode: Int = 0, type: Int = 0, driftMs: Int = 0) {
            checkNotNull(handler) { "engine not created" }.onDecoded(0, snr, 0.1f, audioHz, text, type, 1f, mode, driftMs)
        }

        /** The time drift the service last set on the engine. */
        @Volatile var driftMs = 0L

        @JvmStatic @Implementation
        fun nativeCreate(h: JS8Engine.CallbackHandler, sampleRateHz: Int, submodes: Int, tap: Boolean, qmx: Boolean): Long {
            handler = h
            return 1L
        }

        @JvmStatic @Implementation
        fun nativeCountFrames(myCall: String, myGrid: String, selectedCall: String, text: String, submode: Int): Int =
            maxOf(1, (text.length + 11) / 12)

        @JvmStatic @Implementation
        fun nativeFrameTexts(
            myCall: String,
            myGrid: String,
            selectedCall: String,
            text: String,
            submode: Int,
            id: Boolean,
            data: Boolean
        ): Array<String> = text.chunked(12).toTypedArray()
    }

    @Implementation fun nativeStart(handle: Long): Boolean {
        running = true
        return true
    }

    @Implementation fun nativeStop(handle: Long) {
        running = false
        stopHang?.await(60, java.util.concurrent.TimeUnit.SECONDS)
    }

    @Implementation fun nativeDestroy(handle: Long) {
        running = false
    }

    @Implementation fun nativeIsRunning(handle: Long): Boolean = running

    @Implementation fun nativeSubmitAudio(handle: Long, samples: ShortArray, n: Int, ts: Long): Boolean = true

    @Implementation fun nativeSubmitAudioRaw(handle: Long, samples: ShortArray, n: Int, rate: Int, ts: Long): Boolean = true

    @Implementation fun nativeSetFrequency(handle: Long, hz: Long) {
        frequencyHz = hz
    }

    @Implementation
    fun nativeTransmitMessage(
        handle: Long,
        text: String,
        myCall: String,
        myGrid: String,
        selectedCall: String,
        submode: Int,
        audioFrequencyHz: Double,
        txDelaySec: Double,
        forceIdentify: Boolean,
        forceData: Boolean
    ): Boolean {
        sent += Sent(text, myCall, myGrid, selectedCall, submode, audioFrequencyHz)
        txStartMs = android.os.SystemClock.uptimeMillis()
        return true
    }

    @Implementation fun nativeIsTransmitting(handle: Long): Boolean = txElapsed() in 0 until TX_MS

    @Implementation fun nativeIsTransmittingAudio(handle: Long): Boolean = txElapsed() in AUDIO_AFTER_MS until TX_MS - AUDIO_AFTER_MS

    @Implementation fun nativeTxMillisecondsUntilAudio(handle: Long): Int =
        txElapsed().let { if (it in 0 until AUDIO_AFTER_MS) (AUDIO_AFTER_MS - it).toInt() else -1 }

    @Implementation fun nativeStopTransmit(handle: Long) {
        txStartMs = -1L
    }

    @Implementation fun nativeSetTimeDriftMs(handle: Long, ms: Long) {
        driftMs = ms
    }

    @Implementation fun nativeGetTimeDriftMs(handle: Long): Long = driftMs
}

/** The one place the engine loads its native library: nothing to load on the JVM. */
@Implements(className = "com.js8call.core.JS8Native")
class ShadowJS8Native {
    companion object {
        @JvmStatic @Implementation
        fun load() = Unit
    }
}
