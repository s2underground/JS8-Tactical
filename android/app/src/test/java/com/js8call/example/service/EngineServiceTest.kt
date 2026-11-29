package com.js8call.example.service

import android.Manifest
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.AppBroadcasts
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.FakeJS8Engine
import com.js8call.example.testing.ShadowJS8Native
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The real engine service on the JVM, over [FakeJS8Engine]: the test reports decodes as the engine
 * would and reads what the service broadcasts and what it would put on the air.
 */
@RunWith(RobolectricTestRunner::class)
@Config(instrumentedPackages = ["com.js8call.core"], shadows = [ShadowJS8Native::class, FakeJS8Engine::class])
class EngineServiceTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)
    private val heard = CopyOnWriteArrayList<Intent>()
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { heard += intent }
    }
    private lateinit var service: ServiceController<JS8EngineService>

    @Before fun setUp() {
        AppScreens.resetSingletons()
        FakeJS8Engine.reset()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        prefs.edit().putString("callsign", "N0CALL").putString("grid", "EM96").commit()
        AppBroadcasts.register(app, receiver, IntentFilter().apply {
            for (a in listOf(JS8EngineService.ACTION_ENGINE_STATE, JS8EngineService.ACTION_DECODE, JS8EngineService.ACTION_QUEUE_TX, JS8EngineService.ACTION_TX_STATE)) addAction(a)
        })
        service = Robolectric.buildService(JS8EngineService::class.java).create()
    }

    @After fun tearDown() {
        AppBroadcasts.unregister(receiver)
        runCatching { service.destroy() }
    }

    private fun command(action: String, extras: Intent.() -> Unit = {}) {
        service.get().onStartCommand(Intent(app, JS8EngineService::class.java).setAction(action).apply(extras), 0, 1)
        settle()
    }

    /** Runs the main looper (and its clock) forward until [done], up to [ms] of app time. */
    private fun settle(ms: Long = 2_000, done: () -> Boolean = { false }): Boolean {
        var t = 0L
        while (t < ms) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            if (done()) return true
            Thread.sleep(20) // background threads and sockets run in real time
            t += 50
        }
        return done()
    }

    private fun states() = heard.filter { it.action == JS8EngineService.ACTION_ENGINE_STATE }.map { it.getStringExtra(JS8EngineService.EXTRA_STATE) }
    private fun queuedReplies() = heard.filter { it.action == JS8EngineService.ACTION_QUEUE_TX }.map { it.getStringExtra(JS8EngineService.EXTRA_QUEUE_TX_TEXT) }

    private fun start() {
        command(JS8EngineService.ACTION_START)
        assertTrue("engine running: ${states()}", settle(5_000) { JS8EngineService.STATE_RUNNING in states() })
    }

    @Test fun startsTheEngineAndStops() {
        start()
        assertNotNull(FakeJS8Engine.handler)
        assertTrue(FakeJS8Engine.running)
        command(JS8EngineService.ACTION_STOP)
        assertTrue("stopped: ${states()}", settle { states().lastOrNull() == JS8EngineService.STATE_STOPPED })
    }

    @Test fun aDecodeIsPassedToTheScreens() {
        start()
        FakeJS8Engine.decode("KN4XYZ: @ALLCALL CQ CQ EM73", snr = -7)
        assertTrue(settle { heard.any { it.action == JS8EngineService.ACTION_DECODE } })
        val d = heard.first { it.action == JS8EngineService.ACTION_DECODE }
        assertEquals("KN4XYZ: @ALLCALL CQ CQ EM73", d.getStringExtra(JS8EngineService.EXTRA_TEXT))
    }

    @Test fun withAutoReplyOnAnSnrQueryIsAnswered() {
        prefs.edit().putBoolean("autoreply_enabled", true).commit()
        start()
        FakeJS8Engine.decode("KN4XYZ: N0CALL SNR?", snr = -12)
        assertTrue("reply queued: ${queuedReplies()}", settle { queuedReplies().any { it != null && "KN4XYZ" in it && "SNR -12" in it } })
    }

    @Test fun withAutoReplyOffNothingIsAnswered() {
        start()
        FakeJS8Engine.decode("KN4XYZ: N0CALL SNR?", snr = -12)
        settle(1_000)
        assertEquals(emptyList<String?>(), queuedReplies())
    }

    @Test fun aQueuedMessageGoesToTheEngine() {
        start()
        command(JS8EngineService.ACTION_TRANSMIT_MESSAGE) { putExtra(JS8EngineService.EXTRA_TX_TEXT, "KN4XYZ HELLO") }
        assertTrue("sent: ${FakeJS8Engine.sent}", settle(10_000) { FakeJS8Engine.sent.isNotEmpty() })
        val s = FakeJS8Engine.sent.first()
        assertTrue(s.text, "HELLO" in s.text)
        assertEquals("N0CALL", s.myCall)
        assertEquals("EM96", s.myGrid)
    }

    @Test fun anEmptyMessageIsRefused() {
        start()
        command(JS8EngineService.ACTION_TRANSMIT_MESSAGE) { putExtra(JS8EngineService.EXTRA_TX_TEXT, "   ") }
        settle(1_000)
        assertTrue(FakeJS8Engine.sent.isEmpty())
        assertTrue(heard.any { it.action == JS8EngineService.ACTION_TX_STATE && it.getStringExtra(JS8EngineService.EXTRA_TX_STATE) == JS8EngineService.TX_STATE_FAILED })
    }

    /** A fake rigctld on localhost: records each command, answers RPRT 0 (and a frequency to "f"). */
    private class FakeRigctld : AutoCloseable {
        val server = java.net.ServerSocket(0, 4, java.net.InetAddress.getLoopbackAddress())
        val received = CopyOnWriteArrayList<String>()
        init {
            kotlin.concurrent.thread(isDaemon = true) {
                runCatching {
                    while (!server.isClosed) {
                        val sock = server.accept()
                        kotlin.concurrent.thread(isDaemon = true) {
                            runCatching {
                                sock.use {
                                    val r = it.getInputStream().bufferedReader()
                                    val w = it.getOutputStream()
                                    while (true) {
                                        val line = r.readLine() ?: break
                                        received += line
                                        w.write((if (line.trim() == "f") "14078000\n" else "RPRT 0\n").toByteArray()); w.flush()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        override fun close() = server.close()
    }

    private fun withRig(block: (FakeRigctld) -> Unit) = FakeRigctld().use { rig ->
        prefs.edit().putBoolean("rig_control_enabled", true).putString("rig_type", "network")
            .putString("rigctld_host", "127.0.0.1").putString("rigctld_port", rig.server.localPort.toString()).commit()
        start()
        block(rig)
    }

    @Test fun aFrequencyPickTunesTheRigOverRigctld() = withRig { rig ->
        command(JS8EngineService.ACTION_SET_FREQUENCY) { putExtra(JS8EngineService.EXTRA_FREQUENCY_HZ, 14_078_000L) }
        assertTrue("rigctld got: ${rig.received}", settle(10_000) { rig.received.any { it.trim() == "F 14078000" } })
    }

    @Test fun transmittingKeysAndReleasesPttOverRigctld() = withRig { rig ->
        command(JS8EngineService.ACTION_TRANSMIT_MESSAGE) { putExtra(JS8EngineService.EXTRA_TX_TEXT, "KN4XYZ HELLO") }
        assertTrue("PTT keyed: ${rig.received}", settle(20_000) { rig.received.any { it.trim() == "T 1" } })
        assertTrue("PTT released: ${rig.received}", settle(20_000) { rig.received.any { it.trim() == "T 0" } && rig.received.indexOfLast { it.trim() == "T 0" } > rig.received.indexOfFirst { it.trim() == "T 1" } })
        assertTrue(FakeJS8Engine.sent.any { "HELLO" in it.text })
    }

    // ------------------------------------------------------------------ store and forward

    /** A whole stored-message command, as one last frame, with JS8's checksum on its text. */
    private fun storedCommand(from: String, to: String, command: String, body: String, checksum: String = RelayProtocol.checksum16(body)) =
        FakeJS8Engine.decode("$from: $to $command${if (command.endsWith(":")) "" else " "}$body $checksum", type = 0x3)

    private val held get() = com.js8call.example.storeforward.HeldStore.of(app)

    @Test fun aStoredMessageToUsIsAcknowledged() {
        prefs.edit().putBoolean("autoreply_enabled", true).commit()
        start()
        storedCommand("KN4XYZ", "N0CALL", "MSG", "MEET AT THE BRIDGE")
        assertTrue("ACK queued: ${queuedReplies()}", settle(5_000) { queuedReplies().any { it == "N0CALL: KN4XYZ ACK" } })
    }

    @Test fun aDamagedStoredMessageIsNotAcknowledged() {
        prefs.edit().putBoolean("autoreply_enabled", true).commit()
        start()
        storedCommand("KN4XYZ", "N0CALL", "MSG", "MEET AT THE BRIDGE", checksum = "ZZZ")
        settle(2_000)
        assertTrue(queuedReplies().none { it?.endsWith("ACK") == true })
    }

    @Test fun aMessageForAnotherStationIsHeldAndOfferedWhenTheyAsk() {
        prefs.edit().putBoolean("autoreply_enabled", true).commit()
        start()
        storedCommand("KN4XYZ", "N0CALL", "MSG TO:", "W4QRP RADIO CHECK AT 1800")
        assertTrue("held: ${held.all()}", settle(5_000) { held.all().any { it.to == "W4QRP" && it.from == "KN4XYZ" && "RADIO CHECK" in it.text } })

        // The same again is not held twice.
        storedCommand("KN4XYZ", "N0CALL", "MSG TO:", "W4QRP RADIO CHECK AT 1800")
        settle(1_000)
        assertEquals(1, held.all().count { it.to == "W4QRP" })

        FakeJS8Engine.decode("W4QRP: N0CALL QUERY MSGS", type = 0x3)
        assertTrue("offered: ${queuedReplies()}", settle(5_000) { queuedReplies().any { it != null && "W4QRP" in it && "MSG ID" in it } })
    }

    @Test fun withHoldingOffNothingIsHeld() {
        prefs.edit().putBoolean(com.js8call.example.storeforward.HeldStore.KEY_HOLD, false).commit()
        start()
        storedCommand("KN4XYZ", "N0CALL", "MSG TO:", "W4QRP RADIO CHECK AT 1800")
        settle(2_000)
        assertTrue(held.all().isEmpty())
    }
}
