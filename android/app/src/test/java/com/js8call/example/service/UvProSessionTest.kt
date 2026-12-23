package com.js8call.example.service

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.testing.FakeBluetoothDevice
import com.js8call.example.util.quietly
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The UV-Pro's Bluetooth audio link against a fake radio: the control handshake, audio in (SBC),
 * keying by audio out and the end-of-audio frame that unkeys it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [FakeBluetoothDevice::class])
class UvProSessionTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val control = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val rx = CopyOnWriteArrayList<Pair<Int, Int>>() // (samples, rate)
    private val errors = CopyOnWriteArrayList<String>()
    private var timeouts = 0
    private val listener = object : UvProSession.Listener {
        override fun onRxAudio(samples: ShortArray, sampleRateHz: Int) {
            rx += samples.size to sampleRateHz
        }
        override fun onTxTimeout() {
            timeouts++
        }
        override fun onIoError(message: String) {
            errors += message
        }
    }
    private lateinit var session: UvProSession
    private val drains = mutableListOf<Thread>()

    @Before fun setUp() {
        FakeBluetoothDevice.reset()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        session = UvProSession(app, listener)
    }

    @After fun tearDown() {
        quietly { session.stop() }
    }

    private val adapter get() = app.getSystemService(BluetoothManager::class.java).adapter

    private fun pairRadio(name: String = "UV-PRO") {
        shadowOf(adapter).setEnabled(true)
        val radio = adapter.getRemoteDevice("38:D2:00:00:00:01")
        shadowOf(radio).setName(name)
        shadowOf(adapter).setBondedDevices(setOf(radio))
    }

    /** Everything the app writes on [sock], collected as it comes (the pipe only holds 1 KB). */
    private fun drain(sock: BluetoothSocket): ByteArrayOutputStream {
        val out = ByteArrayOutputStream()
        val sink = shadowOf(sock).outputStreamSink
        drains += thread(isDaemon = true) {
            val buf = ByteArray(4096)
            quietly {
                while (true) {
                    val n = sink.read(buf)
                    if (n < 0) break
                    synchronized(out) { out.write(buf, 0, n) }
                }
            }
        }
        return out
    }

    private fun waitFor(ms: Long = 5_000, done: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            if (done()) return true
            Thread.sleep(10)
        }
        return done()
    }

    /** Starts the session the way the service does (it blocks), answering the radio's handshake. */
    private fun connect(): Pair<BluetoothSocket, ByteArrayOutputStream> {
        var ok: Boolean? = null
        val starter = thread { ok = session.start() }
        assertTrue("control channel opened", waitFor { FakeBluetoothDevice.socketFor(control) != null })
        val ctl = FakeBluetoothDevice.socketFor(control)!!
        val ctlOut = drain(ctl)
        assertTrue("asked for device info", waitFor { synchronized(ctlOut) { ctlOut.size() } > 0 })
        shadowOf(ctl).inputStreamFeeder.apply {
            write(byteArrayOf(0xFF.toByte(), 0x01, 0x00))
            flush()
        }
        starter.join(10_000)
        assertEquals("started: ${session.getLastError()}", true, ok)
        val audio = FakeBluetoothDevice.socketFor(UvProSession.AUDIO_UUID)!!
        return audio to drain(audio)
    }

    @Test fun withoutPermissionOrBluetoothOrARadioItSaysWhy() {
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        assertFalse(session.start())
        assertTrue(session.getLastError()!!.contains("Nearby devices"))
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(adapter).setEnabled(false)
        assertFalse(session.start())
        assertEquals("Bluetooth is off", session.getLastError())
        pairRadio(name = "Headphones")
        assertFalse(session.start())
        assertTrue(session.getLastError()!!.startsWith("Pair the UV-Pro"))
    }

    @Test fun aRadioThatNeverAnswersIsReported() {
        pairRadio()
        assertFalse(session.start()) // three tries, two seconds each
        assertEquals("UV-Pro did not answer on its control channel", session.getLastError())
    }

    @Test fun receivedAudioIsDecodedAndPassedOnInChunks() {
        pairRadio()
        val (audio, _) = connect()
        val enc = SbcEncoder(bitpool = 40, snrAllocation = true)
        val tone = ShortArray(enc.samplesPerFrame) { (8000 * kotlin.math.sin(it * 0.2)).toInt().toShort() }
        val payload = ByteArrayOutputStream().apply { repeat(4) { write(enc.encode(tone)) } }.toByteArray()
        val feeder = shadowOf(audio).inputStreamFeeder
        repeat(40) { feeder.write(UvProSession.frame(UvProSession.CMD_AUDIO, payload)) }
        feeder.flush()
        assertTrue("audio passed on: $rx", waitFor { rx.any { it.first == 3200 && it.second == 32000 } })
    }

    @Test fun silenceKeepsTheClockGoingWhileTheRadioIsQuiet() {
        pairRadio()
        connect()
        assertTrue(waitFor { rx.sumOf { it.first } > 3200 })
        assertTrue("all at 32 kHz", rx.all { it.second == UvProSession.SAMPLE_RATE_HZ })
    }

    @Test fun keyingSendsAudioAndReleasingSendsEndOfAudio() {
        pairRadio()
        val (_, sent) = connect()
        assertTrue("not keyed: release is a no-op", session.setPtt(false))
        assertFalse("audio is dropped until keyed", session.sendTxAudio(ShortArray(512)))
        assertTrue(session.setPtt(true))
        assertTrue("already keyed", session.setPtt(true))
        assertTrue(waitFor { synchronized(sent) { sent.size() } > 0 })
        assertTrue(session.sendTxAudio(ShortArray(4096) { (it % 64 * 100).toShort() }))
        assertTrue(session.setPtt(false))
        val bytes = synchronized(sent) { sent.toByteArray() }
        assertTrue(
            waitFor {
                synchronized(sent) { sent.toByteArray() }.let { b ->
                    b.size >= UvProSession.END_FRAME.size &&
                        b.takeLast(UvProSession.END_FRAME.size) == UvProSession.END_FRAME.toList()
                }
            }
        )
        assertTrue(bytes.size > 100)
        session.stop()
        assertFalse(session.sendTxAudio(ShortArray(128)))
        assertTrue("released while stopped", session.setPtt(false))
    }

    @Test fun theRadioGoingAwayIsAnError() {
        pairRadio()
        val (audio, _) = connect()
        shadowOf(audio).inputStreamFeeder.close()
        assertTrue("error: $errors", waitFor { errors.isNotEmpty() })
        assertNotNull(session.getLastError())
    }
}
