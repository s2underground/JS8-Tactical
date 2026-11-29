package com.js8call.example.testing

import com.js8call.core.JS8Engine
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Stands in for the native JS8 engine so the real engine service runs on the JVM. It accepts
 * audio and transmit requests, records what would have gone on air, and hands the test the
 * service's callback so the test can report decodes as if the engine had heard them.
 *
 * Use with `@Config(instrumentedPackages = ["com.js8call.core"], shadows = [ShadowJS8Native::class, FakeJS8Engine::class])`.
 */
@Implements(JS8Engine::class)
class FakeJS8Engine {
    data class Sent(val text: String, val myCall: String, val myGrid: String, val selectedCall: String, val submode: Int, val audioHz: Double)

    companion object {
        @Volatile var handler: JS8Engine.CallbackHandler? = null
        @Volatile var running = false
        @Volatile var frequencyHz = 0L
        val sent = CopyOnWriteArrayList<Sent>()

        fun reset() { handler = null; running = false; frequencyHz = 0L; sent.clear() }

        /** Reports [text] as decoded, as the native engine would from its decoder thread. */
        fun decode(text: String, snr: Int = -10, audioHz: Float = 1500f, mode: Int = 0, type: Int = 0) {
            checkNotNull(handler) { "engine not created" }.onDecoded(0, snr, 0.1f, audioHz, text, type, 1f, mode, 0)
        }

        @JvmStatic @Implementation
        fun nativeCreate(h: JS8Engine.CallbackHandler, sampleRateHz: Int, submodes: Int, tap: Boolean, qmx: Boolean): Long {
            handler = h
            return 1L
        }

        @JvmStatic @Implementation
        fun nativeCountFrames(myCall: String, myGrid: String, selectedCall: String, text: String, submode: Int): Int =
            maxOf(1, (text.length + 11) / 12)

        @JvmStatic @Implementation
        fun nativeFrameTexts(myCall: String, myGrid: String, selectedCall: String, text: String, submode: Int, id: Boolean, data: Boolean): Array<String> =
            text.chunked(12).toTypedArray()
    }

    @Implementation fun nativeStart(handle: Long): Boolean { running = true; return true }
    @Implementation fun nativeStop(handle: Long) { running = false }
    @Implementation fun nativeDestroy(handle: Long) { running = false }
    @Implementation fun nativeIsRunning(handle: Long): Boolean = running
    @Implementation fun nativeSubmitAudio(handle: Long, samples: ShortArray, n: Int, ts: Long): Boolean = true
    @Implementation fun nativeSubmitAudioRaw(handle: Long, samples: ShortArray, n: Int, rate: Int, ts: Long): Boolean = true
    @Implementation fun nativeSetFrequency(handle: Long, hz: Long) { frequencyHz = hz }

    @Implementation
    fun nativeTransmitMessage(
        handle: Long, text: String, myCall: String, myGrid: String, selectedCall: String,
        submode: Int, audioFrequencyHz: Double, txDelaySec: Double, forceIdentify: Boolean, forceData: Boolean,
    ): Boolean {
        sent += Sent(text, myCall, myGrid, selectedCall, submode, audioFrequencyHz)
        return true
    }
}

/** The one place the engine loads its native library: nothing to load on the JVM. */
@Implements(className = "com.js8call.core.JS8Native")
class ShadowJS8Native {
    companion object {
        @JvmStatic @Implementation fun load() = Unit
    }
}
