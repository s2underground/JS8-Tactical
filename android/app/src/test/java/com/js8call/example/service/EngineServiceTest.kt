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
import com.js8call.example.util.quietly
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        override fun onReceive(context: Context, intent: Intent) {
            heard += intent
        }
    }
    private lateinit var service: ServiceController<JS8EngineService>

    @Before fun setUp() {
        AppScreens.resetSingletons()
        FakeJS8Engine.reset()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        prefs.edit().putString("callsign", "N0CALL").putString("grid", "FN31").commit()
        AppBroadcasts.register(
            app,
            receiver,
            IntentFilter().apply {
                for (a in listOf(
                    JS8EngineService.ACTION_ENGINE_STATE,
                    JS8EngineService.ACTION_DECODE,
                    JS8EngineService.ACTION_QUEUE_TX,
                    JS8EngineService.ACTION_TX_STATE,
                    JS8EngineService.ACTION_ERROR
                )) {
                    addAction(a)
                }
            }
        )
        service = Robolectric.buildService(JS8EngineService::class.java).create()
    }

    @After fun tearDown() {
        AppBroadcasts.unregister(receiver)
        quietly { service.destroy() }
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

    private fun states() = heard.filter {
        it.action == JS8EngineService.ACTION_ENGINE_STATE
    }.map { it.getStringExtra(JS8EngineService.EXTRA_STATE) }
    private fun queuedReplies() = heard.filter {
        it.action == JS8EngineService.ACTION_QUEUE_TX
    }.map { it.getStringExtra(JS8EngineService.EXTRA_QUEUE_TX_TEXT) }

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
        assertEquals("FN31", s.myGrid)
    }

    @Test fun anEmptyMessageIsRefused() {
        start()
        command(JS8EngineService.ACTION_TRANSMIT_MESSAGE) { putExtra(JS8EngineService.EXTRA_TX_TEXT, "   ") }
        settle(1_000)
        assertTrue(FakeJS8Engine.sent.isEmpty())
        assertTrue(
            heard.any {
                it.action == JS8EngineService.ACTION_TX_STATE &&
                    it.getStringExtra(JS8EngineService.EXTRA_TX_STATE) == JS8EngineService.TX_STATE_FAILED
            }
        )
    }

    /** A fake rigctld on localhost: records each command, answers RPRT 0 (and a frequency to "f"). */
    private class FakeRigctld : AutoCloseable {
        val server = java.net.ServerSocket(0, 4, java.net.InetAddress.getLoopbackAddress())
        val received = CopyOnWriteArrayList<String>()

        /** While set, an unkey ("T 0") gets no answer until it is counted down: a radio slow to unkey. */
        @Volatile var holdRelease: java.util.concurrent.CountDownLatch? = null
        init {
            kotlin.concurrent.thread(isDaemon = true) {
                quietly {
                    while (!server.isClosed) {
                        val sock = server.accept()
                        kotlin.concurrent.thread(isDaemon = true) {
                            quietly {
                                sock.use {
                                    val r = it.getInputStream().bufferedReader()
                                    val w = it.getOutputStream()
                                    while (true) {
                                        val line = r.readLine() ?: break
                                        received += line
                                        if (line.trim() == "T 0") holdRelease?.await(10, java.util.concurrent.TimeUnit.SECONDS)
                                        w.write((if (line.trim() == "f") "14078000\n" else "RPRT 0\n").toByteArray())
                                        w.flush()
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
        assertTrue(
            "PTT released: ${rig.received}",
            settle(20_000) {
                rig.received.any { it.trim() == "T 0" } &&
                    rig.received.indexOfLast { it.trim() == "T 0" } > rig.received.indexOfFirst { it.trim() == "T 1" }
            }
        )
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
        assertTrue(
            "held: ${held.all()}",
            settle(5_000) {
                held.all().any {
                    it.to == "W4QRP" && it.from == "KN4XYZ" &&
                        "RADIO CHECK" in it.text
                }
            }
        )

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

    // ------------------------------------------------------------------ on-air privacy: 4-character grid

    @Test fun aGridQueryIsAnsweredWithFourCharactersOnly() {
        prefs.edit().putString("grid", "FN31ab12").putBoolean("autoreply_enabled", true).commit()
        start()
        FakeJS8Engine.decode("KN4XYZ: N0CALL GRID?", type = 0x3)
        assertTrue("reply: ${queuedReplies()}", settle(5_000) { queuedReplies().any { it != null && "GRID FN31" in it } })
        assertTrue(queuedReplies().none { it != null && "FN31PR" in it.uppercase() })
    }

    @Test fun whatGoesOnAirCarriesTheFourCharacterGrid() {
        prefs.edit().putString("grid", "FN31ab12").commit()
        start()
        command(JS8EngineService.ACTION_TRANSMIT_MESSAGE) { putExtra(JS8EngineService.EXTRA_TX_TEXT, "KN4XYZ HELLO") }
        assertTrue(settle(10_000) { FakeJS8Engine.sent.isNotEmpty() })
        assertEquals("FN31", FakeJS8Engine.sent.first().myGrid)
    }

    // ------------------------------------------------------------------ heartbeats

    /** Moves app time forward [minutes], letting due work run. */
    private fun waitMinutes(minutes: Int, done: () -> Boolean = { false }): Boolean {
        repeat(minutes * 12) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
            Thread.sleep(10)
            if (done()) return true
        }
        return done()
    }

    @Test fun heartbeatsGoOutOnTheirInterval() {
        prefs.edit().putString(JS8EngineService.PREF_HEARTBEAT_INTERVAL, "10").putString("grid", "FN31ab12").commit()
        start()
        assertTrue(
            "heartbeat sent: ${FakeJS8Engine.sent}",
            waitMinutes(12) {
                FakeJS8Engine.sent.any {
                    "HB" in it.text ||
                        "HEARTBEAT" in it.text
                }
            }
        )
        assertEquals("FN31", FakeJS8Engine.sent.first().myGrid)
    }

    @Test fun noHeartbeatsUnlessTurnedOn() {
        start()
        waitMinutes(15)
        assertTrue(FakeJS8Engine.sent.toString(), FakeJS8Engine.sent.none { "HB" in it.text || "HEARTBEAT" in it.text })
    }

    @Test fun withAutoReplyOnAHeartbeatIsAcknowledged() {
        prefs.edit().putBoolean("autoreply_enabled", true).commit()
        start()
        FakeJS8Engine.decode("KN4XYZ: @HB HEARTBEAT EM73", snr = -15, type = 0x3)
        assertTrue("ack: ${queuedReplies()}", settle(5_000) { queuedReplies().any { it == "N0CALL: KN4XYZ HEARTBEAT SNR -15" } })
    }

    // ------------------------------------------------------------------ time, transmit control, lifecycle

    @Test fun oneShotTimeSyncTakesTheNextDecodesDrift() {
        start()
        command(JS8EngineService.ACTION_TIME_SYNC_ONCE)
        FakeJS8Engine.decode("KN4XYZ: @ALLCALL CQ CQ EM73", driftMs = 420)
        assertTrue("engine drift: ${FakeJS8Engine.driftMs}", settle(5_000) { FakeJS8Engine.driftMs == 420L })
    }

    @Test fun aSetDriftReachesTheEngine() {
        start()
        command(JS8EngineService.ACTION_SET_TIME_DRIFT) { putExtra(JS8EngineService.EXTRA_TIME_DRIFT_MS, -1300L) }
        assertTrue(settle { FakeJS8Engine.driftMs == -1300L })
    }

    @Test fun haltStopsATransmissionAndReleasesPtt() = withRig { rig ->
        command(JS8EngineService.ACTION_TRANSMIT_MESSAGE) { putExtra(JS8EngineService.EXTRA_TX_TEXT, "KN4XYZ A LONG MESSAGE") }
        assertTrue(settle(10_000) { rig.received.any { it.trim() == "T 1" } })
        command(JS8EngineService.ACTION_HALT_TX)
        assertTrue("stopped", settle(5_000) { FakeJS8Engine.txStartMs == -1L })
        assertTrue("PTT released: ${rig.received}", settle(5_000) { rig.received.last().trim() == "T 0" })
    }

    @Test fun aRadioSlowToUnkeyAfterStopIsReportedAtOnce() = withRig { rig ->
        // Alpha.8 field report: after Stop the radio didn't answer the unkey for 11 s, and
        // nothing on screen said it might still be transmitting.
        val hold = java.util.concurrent.CountDownLatch(1)
        rig.holdRelease = hold
        // However this test ends, the fake radio answers, so no unkey is left hanging for the next test
        try {
            slowUnkeyIsReported(rig, hold)
        } finally {
            hold.countDown()
        }
    }

    private fun slowUnkeyIsReported(rig: FakeRigctld, hold: java.util.concurrent.CountDownLatch) {
        command(JS8EngineService.ACTION_TRANSMIT_MESSAGE) { putExtra(JS8EngineService.EXTRA_TX_TEXT, "KN4XYZ A LONG MESSAGE") }
        assertTrue(settle(10_000) { rig.received.any { it.trim() == "T 1" } })
        command(JS8EngineService.ACTION_HALT_TX)
        assertTrue("unkey sent: ${rig.received}", settle(5_000) { rig.received.last().trim() == "T 0" })
        val nm = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        val stuckTitle = app.getString(com.js8call.example.R.string.ptt_stuck_title)
        fun warningUp() = nm.allNotifications.any { it.extras.getCharSequence(android.app.Notification.EXTRA_TITLE) == stuckTitle }
        assertFalse("no warning before the wait", warningUp())

        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(3_100))
        val errors = heard.filter { it.action == JS8EngineService.ACTION_ERROR }
            .map { it.getStringExtra(JS8EngineService.EXTRA_ERROR_MESSAGE).orEmpty() }
        assertTrue("errors: $errors", errors.any { "hasn't confirmed it stopped transmitting" in it })
        assertTrue("notified", warningUp())

        // The radio answers: the warning goes away
        hold.countDown()
        assertTrue("warning cleared", settle(10_000) { !warningUp() })
    }

    @Test fun aRadioThatUnkeysPromptlyAfterStopRaisesNoWarning() = withRig { rig ->
        command(JS8EngineService.ACTION_TRANSMIT_MESSAGE) { putExtra(JS8EngineService.EXTRA_TX_TEXT, "KN4XYZ A LONG MESSAGE") }
        assertTrue(settle(10_000) { rig.received.any { it.trim() == "T 1" } })
        command(JS8EngineService.ACTION_HALT_TX)
        assertTrue("PTT released: ${rig.received}", settle(5_000) { rig.received.last().trim() == "T 0" })
        settle(4_000)
        val errors = heard.filter { it.action == JS8EngineService.ACTION_ERROR }
            .map { it.getStringExtra(JS8EngineService.EXTRA_ERROR_MESSAGE).orEmpty() }
        assertTrue("errors: $errors", errors.none { "hasn't confirmed" in it })
    }

    @Test fun aStoredMessageToUsShowsANotification() {
        start()
        storedCommand("KN4XYZ", "N0CALL", "MSG", "MEET AT THE BRIDGE")
        val nm = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        assertTrue(
            "notified",
            settle(5_000) {
                nm.allNotifications.any { n ->
                    n.extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.contains("MEET") ==
                        true ||
                        n.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.contains("KN4XYZ") == true
                }
            }
        )
        assertTrue("on the messages channel", nm.allNotifications.any { it.channelId == AlertChannels.MESSAGES })
    }

    @Test fun exitStopsTheEngineAndTheService() {
        start()
        command(JS8EngineService.ACTION_EXIT)
        assertTrue(settle(5_000) { !FakeJS8Engine.running })
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
    }

    // ------------------------------------------------------------------ relays

    private fun signed(body: String) = "$body ${RelayProtocol.checksum16(body)}"

    @Test fun withRelayingOffNothingIsForwarded() {
        start()
        FakeJS8Engine.decode("KN4XYZ: N0CALL> ${signed("K2XYZ> MEET AT 1800")}", type = 0x2)
        settle(2_000)
        assertTrue(queuedReplies().toString(), queuedReplies().isEmpty())
    }

    @Test fun aRelayForAnotherStationIsForwardedWithItsSender() {
        prefs.edit().putBoolean("relay_enabled", true).commit()
        start()
        FakeJS8Engine.decode("KN4XYZ: N0CALL> ${signed("K2XYZ> MEET AT 1800")}", type = 0x2)
        assertTrue("forwarded: ${queuedReplies()}", settle(5_000) { queuedReplies().any { it == "K2XYZ> MEET AT 1800 *DE* KN4XYZ" } })
    }

    @Test fun aRelayToUsIsAcknowledgedBackAlongItsPath() {
        prefs.edit().putBoolean("relay_enabled", true).commit()
        start()
        FakeJS8Engine.decode("KN4XYZ: N0CALL> ${signed("HELLO THERE")}", type = 0x2)
        assertTrue("ack: ${queuedReplies()}", settle(5_000) { queuedReplies().any { it == "KN4XYZ ACK" } })
    }

    @Test fun aRelayedQueryIsAnsweredBackAlongItsPath() {
        prefs.edit().putBoolean("relay_enabled", true).putBoolean("autoreply_enabled", true).commit()
        start()
        FakeJS8Engine.decode("KN4XYZ: N0CALL> ${signed("SNR? *DE* K3AAA")}", snr = -9, type = 0x2)
        assertTrue(
            "reply: ${queuedReplies()}",
            settle(5_000) {
                queuedReplies().any {
                    it != null && it.startsWith("KN4XYZ>K3AAA") &&
                        "SNR" in it
                }
            }
        )
    }

    // ------------------------------------------------------------------ Net Switcher and scheduled reports

    /** A net on 40 m that runs now (UTC), Fast speed, heartbeats every 10 min; home is 20 m. */
    private fun netOnNow() {
        val m = ((System.currentTimeMillis() / 60_000L) % 1440).toInt()
        val net = com.js8call.example.nets.NetSchedule.Net(
            id = "n1",
            name = "Test net",
            dialHz = 7_078_000L,
            startMin = (m - 30 + 1440) % 1440,
            endMin = (m + 30) % 1440,
            speed = JS8EngineService.SUBMODE_FAST,
            heartbeatMin = 10
        )
        val store = com.js8call.example.nets.NetStore.of(app)
        store.save(listOf(net), com.js8call.example.nets.NetSchedule.Home(dialHz = 14_078_000L))
        // On home (20 m), put there by the switcher: not a change made by hand. Set before the
        // switcher is on: the service hears every change to the dial setting.
        store.lastSetDialHz = 14_078_000L
        prefs.edit().putString("last_frequency", "14078000").commit()
        java.io.File(app.filesDir, "net_switch_log.txt").delete()
        store.enabled = true
    }

    private fun netLog() = com.js8call.example.nets.NetStore.of(app).readLog().map { it.text }

    @Test fun theNetSwitcherTunesTheRigWhenANetIsOn() {
        netOnNow()
        withRig { rig ->
            assertTrue("switched: ${netLog()}", settle(20_000) { netLog().any { it.startsWith("On Test net") } })
            assertTrue("rigctld got: ${rig.received}", settle(5_000) { rig.received.any { it.trim() == "F 7078000" } })
            assertEquals(JS8EngineService.SUBMODE_FAST, prefs.getInt(JS8EngineService.PREF_TX_SUBMODE, -1))
            assertEquals("10", prefs.getString(JS8EngineService.PREF_HEARTBEAT_INTERVAL, null))
            assertEquals("7078000", prefs.getString("last_frequency", null))

            // Turned by hand to another dial: the switcher steps back until the next change.
            // (as the band picker does: it saves the dial, and the service follows the setting)
            prefs.edit().putString("last_frequency", "3578000").commit()
            assertTrue("paused: ${netLog()}", settle(5_000) { netLog().any { it.startsWith("Paused: frequency changed by hand") } })
            assertTrue(com.js8call.example.nets.NetStore.of(app).overrideUntilMs > System.currentTimeMillis())
        }
    }

    @Test fun withoutRigControlTheNetSwitcherAsksTheOperator() {
        netOnNow()
        start()
        assertTrue("switched: ${netLog()}", settle(20_000) { netLog().any { it.startsWith("On Test net") } })
        assertTrue(netLog().toString(), netLog().any { "asked you to change it" in it })
        val nm = app.getSystemService(android.app.NotificationManager::class.java)
        val ask = shadowOf(nm).allNotifications.single { shadowOf(it).contentTitle?.toString()?.contains("7.078") == true }
        assertEquals(AlertChannels.ALERTS, ask.channelId)
        assertNotNull("its channel exists, or Android drops it", nm.getNotificationChannel(ask.channelId))
    }

    @Test fun withTheNetSwitcherOffNothingChanges() {
        netOnNow()
        com.js8call.example.nets.NetStore.of(app).enabled = false
        start()
        settle(17_000)
        assertTrue(netLog().isEmpty())
        assertEquals("14078000", prefs.getString("last_frequency", null))
    }

    @Test fun aScheduledReportGoesOutWhenDue() {
        val now = System.currentTimeMillis()
        com.js8call.example.reports.ReportStore.of(app).put(
            com.js8call.example.reports.ReportDrafts.Draft(
                id = "r1",
                kind = "SITREP",
                values = mapOf("S" to "GREEN"),
                schedule = com.js8call.example.reports.ReportDrafts.Schedule(now - 1_000L),
                createdMs = now,
                updatedMs = now
            )
        )
        start()
        val q = {
            com.js8call.example.ui.TransmitViewModel.of(app).queue.value.orEmpty().map { it.message.text } +
                FakeJS8Engine.sent.map { it.text }
        }
        assertTrue("queued: ${q()}", settle(20_000) { q().any { "#SITREP S:GREEN" in it } })
    }
}
