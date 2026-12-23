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
import com.js8call.example.testing.FakeDirectSerial
import com.js8call.example.testing.FakeHamlib
import com.js8call.example.testing.FakeJS8Engine
import com.js8call.example.testing.FakeQmxSerial
import com.js8call.example.testing.FakeUsbRadio
import com.js8call.example.testing.FakeUsbSerial
import com.js8call.example.testing.ShadowJS8Native
import com.js8call.example.util.quietly
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * The engine service driving a USB radio: Hamlib CAT (a Xiegu G90 on a Digirig), RTS PTT alone,
 * a (tr)uSDX and a QMX, each over a fake USB port the test plays the radio on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    instrumentedPackages = ["com.js8call.core"],
    shadows = [
        ShadowJS8Native::class, FakeJS8Engine::class, FakeUsbSerial::class,
        FakeHamlib::class, FakeDirectSerial::class, FakeQmxSerial::class
    ]
)
class UsbRadioServiceTest {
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
        FakeUsbRadio.reset()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        prefs.edit().putString("callsign", "N0CALL").putString("grid", "FN31").putBoolean("rig_control_enabled", true).commit()
        AppBroadcasts.register(
            app,
            receiver,
            IntentFilter().apply {
                addAction(JS8EngineService.ACTION_ENGINE_STATE)
                addAction(JS8EngineService.ACTION_ERROR)
                addAction(JS8EngineService.ACTION_RADIO_FREQUENCY)
            }
        )
        service = Robolectric.buildService(JS8EngineService::class.java).create()
        // The rig teardown runs on its own thread and outlives the service of the test before.
        // (A start goes ahead anyway once one has run for 20 s.)
        val since = ReflectionHelpers.getStaticField<Long>(JS8EngineService::class.java, "rigTeardownSinceMs")
        while (teardownPending() && System.currentTimeMillis() - since < 20_500) Thread.sleep(50)
    }

    private fun teardownPending() = ReflectionHelpers.getStaticField<Boolean>(JS8EngineService::class.java, "rigTeardownPending")

    @After fun tearDown() {
        AppBroadcasts.unregister(receiver)
        quietly { service.destroy() }
    }

    private fun command(action: String, extras: Intent.() -> Unit = {}) {
        service.get().onStartCommand(Intent(app, JS8EngineService::class.java).setAction(action).apply(extras), 0, 1)
        settle()
    }

    private fun settle(ms: Long = 2_000, done: () -> Boolean = { false }): Boolean {
        var t = 0L
        while (t < ms) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            if (done()) return true
            Thread.sleep(20)
            t += 50
        }
        return done()
    }

    private fun states() = heard.filter {
        it.action == JS8EngineService.ACTION_ENGINE_STATE
    }.map { it.getStringExtra(JS8EngineService.EXTRA_STATE) }
    private fun errors() = heard.filter {
        it.action == JS8EngineService.ACTION_ERROR
    }.map { it.getStringExtra(JS8EngineService.EXTRA_ERROR_MESSAGE).orEmpty() }

    private fun radio(
        type: String,
        vendorId: Int = 0x10c4,
        productId: Int = 0xea60,
        extra: android.content.SharedPreferences.Editor.() -> Unit = {
        }
    ) {
        val port = FakeUsbRadio.plugIn(app, vendorId, productId)
        prefs.edit().putString("rig_type", type).putString("rig_hamlib_usb_port", port).apply(extra).commit()
    }

    private fun startRunning() {
        command(JS8EngineService.ACTION_START)
        assertTrue("running: ${states()} errors: ${errors()}", settle(8_000) { JS8EngineService.STATE_RUNNING in states() })
    }

    private fun tune(hz: Long) = command(JS8EngineService.ACTION_SET_FREQUENCY) { putExtra(JS8EngineService.EXTRA_FREQUENCY_HZ, hz) }
    private fun send(text: String) = command(JS8EngineService.ACTION_TRANSMIT_MESSAGE) { putExtra(JS8EngineService.EXTRA_TX_TEXT, text) }

    // ------------------------------------------------------------------ Hamlib CAT (G90 on a Digirig)

    @Test fun hamlibOpensTheChosenRigTunesItAndKeysPtt() {
        radio("hamlib_usb") { putString("rig_hamlib_model", "3088") } // Hamlib: Xiegu G90
        startRunning()
        assertTrue("opened: ${FakeHamlib.opens}", settle(5_000) { FakeHamlib.opens.any { it.model == 3088 } })
        tune(14_078_000)
        assertTrue("tuned: ${FakeHamlib.frequencies}", settle(5_000) { 14_078_000L in FakeHamlib.frequencies })
        send("KN4XYZ HELLO")
        assertTrue("PTT on: ${FakeHamlib.ptt}", settle(15_000) { true in FakeHamlib.ptt })
        assertTrue("PTT off after: ${FakeHamlib.ptt}", settle(15_000) { FakeHamlib.ptt.lastIndexOf(false) > FakeHamlib.ptt.indexOf(true) })
        assertTrue(FakeJS8Engine.sent.any { "HELLO" in it.text })
    }

    @Test fun aFrequencyTheRadioIgnoresIsReportedWithTheDialItIsOn() {
        // Issue #124: a 7,110 MHz entry was "set" while the radio stayed on 7.078 MHz
        radio("hamlib_usb") { putString("rig_hamlib_model", "1036") } // Hamlib: FT-891
        startRunning()
        assertTrue("opened: ${FakeHamlib.opens}", settle(5_000) { FakeHamlib.opens.isNotEmpty() })
        FakeHamlib.dialReads = 7_078_000L
        tune(7_110_000_000)
        assertTrue(
            "errors: ${errors()}",
            settle(5_000) { errors().any { "didn't go to 7110 MHz" in it && "reads 7.078 MHz" in it } }
        )
        val dials = heard.filter { it.action == JS8EngineService.ACTION_RADIO_FREQUENCY }
            .map { it.getLongExtra(JS8EngineService.EXTRA_RADIO_FREQUENCY_HZ, 0L) }
        assertTrue("dial shown: $dials", 7_078_000L in dials)
    }

    @Test fun aRadioThatTunesOrCantSayRaisesNoDialError() {
        radio("hamlib_usb") { putString("rig_hamlib_model", "1036") }
        startRunning()
        assertTrue("opened: ${FakeHamlib.opens}", settle(5_000) { FakeHamlib.opens.isNotEmpty() })
        tune(7_078_000)
        FakeHamlib.dialReads = -1L
        tune(14_078_000)
        assertTrue("tuned: ${FakeHamlib.frequencies}", settle(5_000) { 14_078_000L in FakeHamlib.frequencies })
        settle(1_000) // let the readback's result reach the main thread
        assertTrue("errors: ${errors()}", errors().none { "didn't go to" in it })
    }

    @Test fun aRadioSettingsChangeRestartsOnceTheOldRigLinkHasClosed() {
        // 11-30: closing an X6200's link took a second; the restart came first, was refused
        // ("Rig control is still stopping") and the receiver stayed off.
        radio("hamlib_usb") { putString("rig_hamlib_model", "3091") }
        startRunning()
        assertTrue("opened: ${FakeHamlib.opens}", settle(5_000) { FakeHamlib.opens.isNotEmpty() })
        FakeHamlib.closeDelayMs = 2_500
        val opensBefore = FakeHamlib.opens.size
        prefs.edit().putString("rig_serial_baud", "9600").commit()
        assertTrue(
            "reopened: ${FakeHamlib.opens} errors: ${errors()}",
            settle(30_000) { FakeHamlib.opens.size > opensBefore }
        )
        assertTrue("errors: ${errors()}", errors().none { "still stopping" in it })
    }

    @Test fun hamlibWithoutARigModelSaysSo() {
        radio("hamlib_usb") { putString("rig_hamlib_model", "0") }
        command(JS8EngineService.ACTION_START)
        assertTrue("error: ${errors()}", settle(5_000) { errors().any { "rig model" in it } })
        assertTrue(FakeHamlib.opens.isEmpty())
    }

    // ------------------------------------------------------------------ RTS PTT only

    @Test fun rtsPttKeysTheSerialLine() {
        radio("rts_ptt")
        startRunning()
        assertTrue("port opened: ${FakeUsbSerial.opened}", settle(5_000) { FakeUsbSerial.opened.isNotEmpty() })
        send("KN4XYZ HELLO")
        assertTrue("RTS: ${FakeUsbSerial.rts}", settle(15_000) { true in FakeUsbSerial.rts })
        assertTrue(
            "RTS released: ${FakeUsbSerial.rts}",
            settle(15_000) {
                FakeUsbSerial.rts.lastIndexOf(false) >
                    FakeUsbSerial.rts.indexOf(true)
            }
        )
    }

    // ------------------------------------------------------------------ (tr)uSDX

    @Test fun truSdxStreamsTunesAndTransmitsOverItsSerialPort() {
        radio("trusdx_serial", 0x1a86, 0x7523)
        startRunning()
        assertTrue(settle(5_000) { FakeDirectSerial.isOpen })
        assertTrue(
            "audio streaming on: ${FakeDirectSerial.writtenText()}",
            settle(5_000) {
                Regex("UA[12];").containsMatchIn(FakeDirectSerial.writtenText())
            }
        )

        // The radio streams receive audio, with a CAT reply in the middle.
        FakeDirectSerial.radioSends(
            byteArrayOf('U'.code.toByte(), 'S'.code.toByte()) + ByteArray(600) {
                0x80.toByte()
            } + ";FA00007078000;".toByteArray()
        )
        settle(500)

        tune(14_078_000)
        assertTrue(
            "tuned: ${FakeDirectSerial.writtenText().takeLast(200)}",
            settle(5_000) {
                "FA00014078000;" in
                    FakeDirectSerial.writtenText()
            }
        )
        send("KN4XYZ HELLO")
        assertTrue("TX: ${FakeDirectSerial.writtenText().takeLast(200)}", settle(15_000) { "TX0;" in FakeDirectSerial.writtenText() })
        assertTrue(
            "back to RX",
            settle(15_000) {
                FakeDirectSerial.writtenText().lastIndexOf("RX;") >
                    FakeDirectSerial.writtenText().indexOf("TX0;")
            }
        )
    }

    @Test fun truSdxWithoutADeviceDoesNotStart() {
        prefs.edit().putString("rig_type", "trusdx_serial").putString("rig_hamlib_usb_port", "android-usb:99:0").commit()
        command(JS8EngineService.ACTION_START)
        assertTrue("error: ${errors()}", settle(5_000) { errors().any { "TruSDX" in it } })
        assertTrue(JS8EngineService.STATE_RUNNING !in states())
    }

    // ------------------------------------------------------------------ QMX

    @Test fun qmxIdentifiesTunesAndKeysOverCat() {
        radio("qmx_serial", 0x0483, 0xa34c)
        FakeQmxSerial.autoReplies["ID;"] = "ID020;"
        startRunning()
        assertTrue("identify: ${FakeQmxSerial.writtenText()}", settle(5_000) { "ID;" in FakeQmxSerial.writtenText() })
        tune(7_078_000)
        assertTrue("tuned: ${FakeQmxSerial.writtenText()}", settle(5_000) { "FA00007078000;" in FakeQmxSerial.writtenText() })
        send("KN4XYZ HELLO")
        assertTrue("TX: ${FakeQmxSerial.writtenText()}", settle(15_000) { "TX;" in FakeQmxSerial.writtenText() })
        assertTrue(
            "RX after",
            settle(15_000) {
                FakeQmxSerial.writtenText().lastIndexOf("RX;") > FakeQmxSerial.writtenText().indexOf("TX;")
            }
        )
    }

    @Test fun qmxThatNeverAnswersDoesNotStart() {
        radio("qmx_serial", 0x0483, 0xa34c)
        command(JS8EngineService.ACTION_START)
        assertTrue("error: ${errors()}", settle(6_000) { errors().any { "QMX" in it } })
        assertTrue(JS8EngineService.STATE_RUNNING !in states())
    }

    @Test fun aStopAfterTheServiceIsGoneStillFinishesTheRigTeardown() {
        radio("hamlib_usb") { putString("rig_hamlib_model", "3088") }
        startRunning()
        val gone = service.get()
        service.destroy()
        assertTrue("teardown after destroy", settle(10_000) { !teardownPending() })
        // A worker finishing late calls stop on the destroyed service, with rig control still marked active.
        ReflectionHelpers.setField(gone, "rigControlMode", "hamlib_usb")
        ReflectionHelpers.callInstanceMethod<Unit>(gone, "stopEngine")
        assertTrue("a late stop must not leave rig control marked as stopping", settle(10_000) { !teardownPending() })
    }
}
