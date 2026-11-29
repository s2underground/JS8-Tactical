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
            Thread.sleep(5)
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

    @Test fun frequencyChangesReachTheEngine() {
        start()
        command(JS8EngineService.ACTION_SET_FREQUENCY) { putExtra(JS8EngineService.EXTRA_FREQUENCY_HZ, 14_078_000L) }
        assertTrue("engine dial: ${FakeJS8Engine.frequencyHz}", settle { FakeJS8Engine.frequencyHz == 14_078_000L })
    }
}
