package com.js8call.example

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.lifecycle.ViewModelProvider
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.model.EngineState
import com.js8call.example.service.JS8EngineService
import com.js8call.example.testing.AppScreens
import com.js8call.example.ui.DecodeViewModel
import com.js8call.example.ui.MonitorViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers

/** What the main screen does with the engine's broadcasts and with the intents it is opened by. */
@RunWith(RobolectricTestRunner::class)
class MainActivityEventsTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)

    @Before fun setUp() {
        AppScreens.resetSingletons()
        prefs.edit().putString("callsign", "N0CALL").putString("grid", "FN31").commit()
    }

    private fun send(action: String, extras: Intent.() -> Unit = {}) {
        AppBroadcasts.send(app, Intent(action).apply(extras))
        AppScreens.idle()
    }

    private fun models(s: ActivityScenario<MainActivity>): Pair<DecodeViewModel, MonitorViewModel> {
        var r: Pair<DecodeViewModel, MonitorViewModel>? = null
        s.onActivity { a -> r = ViewModelProvider(a)[DecodeViewModel::class.java] to ViewModelProvider(a)[MonitorViewModel::class.java] }
        return r!!
    }

    @Test fun decodesAndOwnSendsReachTheDecodeList() = AppScreens.withApp { s ->
        val (decodes, monitor) = models(s)
        send(JS8EngineService.ACTION_DECODE) {
            putExtra(JS8EngineService.EXTRA_TEXT, "KN4XYZ: CQ")
            putExtra(JS8EngineService.EXTRA_SNR, -9)
            putExtra(JS8EngineService.EXTRA_TYPE, 3)
            putExtra(JS8EngineService.EXTRA_FREQ, 1500f)
        }
        send(JS8EngineService.ACTION_TX_SENT) {
            putExtra(JS8EngineService.EXTRA_TX_SENT_TEXT, "N0CALL: HI")
            putExtra(JS8EngineService.EXTRA_TX_SENT_FREQ, 1200f)
        }
        send(JS8EngineService.ACTION_TX_SENT) // no text: ignored
        assertEquals(listOf("KN4XYZ: CQ", "N0CALL: HI"), decodes.decodes.value!!.map { it.text })
        assertEquals(-9, monitor.status.value!!.snr)
    }

    @Test fun engineStatusRadioAndClock() = AppScreens.withApp { s ->
        val (_, monitor) = models(s)
        send(JS8EngineService.ACTION_ENGINE_STATE) { putExtra(JS8EngineService.EXTRA_STATE, JS8EngineService.STATE_STARTING) }
        assertEquals(EngineState.STARTING, monitor.status.value!!.state)
        send(JS8EngineService.ACTION_ENGINE_STATE) { putExtra(JS8EngineService.EXTRA_STATE, JS8EngineService.STATE_RUNNING) }
        assertEquals(true, monitor.isRunning.value)
        send(JS8EngineService.ACTION_AUDIO_DEVICE) { putExtra(JS8EngineService.EXTRA_AUDIO_DEVICE, "USB Headset") }
        assertEquals("USB Headset", monitor.status.value!!.audioDevice)
        send(JS8EngineService.ACTION_RADIO_FREQUENCY) { putExtra(JS8EngineService.EXTRA_RADIO_FREQUENCY_HZ, 7_078_000L) }
        assertEquals(7_078_000L, monitor.radioFrequency.value)
        send(JS8EngineService.ACTION_RADIO_FREQUENCY) { putExtra(JS8EngineService.EXTRA_RADIO_FREQUENCY_HZ, 0L) }
        assertEquals("zero ignored", 7_078_000L, monitor.radioFrequency.value)
        send(JS8EngineService.ACTION_TIME_DRIFT) { putExtra(JS8EngineService.EXTRA_TIME_DRIFT_MS, 250L) }
        assertEquals(250L, monitor.status.value!!.timeDriftMs)
        send(JS8EngineService.ACTION_RIG_STATUS) { putExtra(JS8EngineService.EXTRA_RIG_CONNECTED, true) }
        assertEquals(true, monitor.rigConnected.value)
        // Two, not more: Robolectric's stand-in canvas keeps a text record of every draw of the waterfall.
        repeat(2) {
            send(JS8EngineService.ACTION_SPECTRUM) {
                putExtra(JS8EngineService.EXTRA_BINS, FloatArray(64) { -90f })
                putExtra(JS8EngineService.EXTRA_BIN_HZ, 46.9f)
                putExtra(JS8EngineService.EXTRA_POWER_DB, -80f)
                putExtra(JS8EngineService.EXTRA_PEAK_DB, -60f)
            }
        }
        assertEquals(64, monitor.spectrum.value!!.bins.size)
        send(JS8EngineService.ACTION_SPECTRUM) // no bins: ignored
        send(JS8EngineService.ACTION_ERROR) { putExtra(JS8EngineService.EXTRA_ERROR_MESSAGE, "Rig control is still stopping.") }
        assertEquals("Rig control is still stopping.", monitor.status.value!!.errorMessage)
        send(JS8EngineService.ACTION_ENGINE_STATE) { putExtra(JS8EngineService.EXTRA_STATE, "nonsense") }
        assertEquals(EngineState.ERROR, monitor.status.value!!.state)
        send(JS8EngineService.ACTION_ENGINE_STATE) { putExtra(JS8EngineService.EXTRA_STATE, JS8EngineService.STATE_STOPPED) }
        assertEquals(false, monitor.isRunning.value)
    }

    private fun engine(state: String) = send(JS8EngineService.ACTION_ENGINE_STATE) { putExtra(JS8EngineService.EXTRA_STATE, state) }

    private fun notificationsAskedFor(a: MainActivity) =
        shadowOf(a).lastRequestedPermission?.requestedPermissions?.contains(Manifest.permission.POST_NOTIFICATIONS) == true

    @Test fun notificationsAreAskedForOnceWhenTheReceiverRuns() = AppScreens.withApp { s ->
        s.onActivity { assertFalse("not before the receiver runs", notificationsAskedFor(it)) }
        engine(JS8EngineService.STATE_RUNNING)
        s.onActivity { a ->
            assertTrue(notificationsAskedFor(a))
            val asked = shadowOf(a).lastRequestedPermission
            // Cut short by another question: no answer, so it may be asked again.
            a.onRequestPermissionsResult(asked.requestCode, emptyArray(), intArrayOf())
            assertFalse(prefs.getBoolean("notifications_asked", false))
            a.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, intArrayOf(PackageManager.PERMISSION_DENIED))
            assertTrue(prefs.getBoolean("notifications_asked", false))
        }
    }

    @Test fun aNoToNotificationsIsNotAskedAgain() {
        prefs.edit().putBoolean("notifications_asked", true).commit()
        AppScreens.withApp { s ->
            engine(JS8EngineService.STATE_RUNNING)
            s.onActivity { assertFalse(notificationsAskedFor(it)) }
        }
    }

    @Test fun notificationsAlreadyAllowedAreNotAskedFor() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        AppScreens.withApp { s ->
            engine(JS8EngineService.STATE_RUNNING)
            s.onActivity { assertFalse(notificationsAskedFor(it)) }
        }
    }

    @Test fun warningsAndALostSoundCard() = AppScreens.withApp { _ ->
        send(JS8EngineService.ACTION_WARNING) {
            putExtra(JS8EngineService.EXTRA_ERROR_MESSAGE, "came back")
            putExtra(JS8EngineService.EXTRA_WARNING_QUIET, true)
        }
        assertEquals("came back", ShadowToast.getTextOfLatestToast())
        val dialogs = ShadowDialog.getShownDialogs().size
        send(JS8EngineService.ACTION_WARNING) { putExtra(JS8EngineService.EXTRA_ERROR_MESSAGE, "check the cable") }
        assertEquals(dialogs + 1, ShadowDialog.getShownDialogs().size)
        assertTrue(AppScreens.texts(AppScreens.dialog().window!!.decorView).contains("check the cable"))
        AppScreens.dialog().dismiss()
        send(JS8EngineService.ACTION_WARNING) // no message: nothing
        send(JS8EngineService.ACTION_AUDIO_DEVICE_LOST) { putExtra(JS8EngineService.EXTRA_AUDIO_DEVICE, "USB Headset") }
        assertTrue("${ShadowToast.getTextOfLatestToast()}", ShadowToast.getTextOfLatestToast().contains("USB Headset"))
    }

    @Test fun aRestartRequestNeedsOurOwnNotificationsToken() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val forged = Intent(
            app,
            MainActivity::class.java
        ).putExtra(MainActivity.EXTRA_RESTART_RECEIVER, true).putExtra(MainActivity.EXTRA_RESTART_TOKEN, "guess")
        ActivityScenario.launch<MainActivity>(forged).use {
            AppScreens.idle()
            assertNull(
                "a forged request starts nothing",
                generateSequence { shadowOf(app).nextStartedService }.firstOrNull {
                    it.action ==
                        JS8EngineService.ACTION_START
                }
            )
        }
        val token = MainActivity.newRestartToken(app)
        val real = Intent(
            app,
            MainActivity::class.java
        ).putExtra(MainActivity.EXTRA_RESTART_RECEIVER, true).putExtra(MainActivity.EXTRA_RESTART_TOKEN, token)
        ActivityScenario.launch<MainActivity>(real).use {
            AppScreens.idle()
            val started = generateSequence { shadowOf(app).nextStartedService }.toList()
            assertTrue(started.map { it.action }.toString(), started.any { it.action == JS8EngineService.ACTION_START })
            assertEquals(app.getString(R.string.receiver_restarted), ShadowToast.getTextOfLatestToast())
        }
        // Used up: the same token doesn't work twice.
        ActivityScenario.launch<MainActivity>(real).use {
            AppScreens.idle()
            assertFalse(generateSequence { shadowOf(app).nextStartedService }.any { it.action == JS8EngineService.ACTION_START })
        }
    }

    @Test fun aMessageNotificationOpensTheThread() {
        val i = Intent(app, MainActivity::class.java).putExtra("open_messages", true).putExtra("callsign", "KN4XYZ")
        ActivityScenario.launch<MainActivity>(i).use { s ->
            AppScreens.idle()
            assertEquals(R.id.navigation_conversation, AppScreens.currentDestination(s))
        }
        ActivityScenario.launch<MainActivity>(Intent(app, MainActivity::class.java).putExtra("open_messages", true)).use { s ->
            AppScreens.idle()
            assertEquals(R.id.navigation_messages, AppScreens.currentDestination(s))
        }
    }

    private fun airspy(): UsbDevice {
        val device = Shadow.newInstanceOf(UsbDevice::class.java)
        ReflectionHelpers.setField(device, "mName", "/dev/bus/usb/001/009")
        ReflectionHelpers.setField(device, "mVendorId", 0x03EB)
        ReflectionHelpers.setField(device, "mProductId", 0x800C)
        ReflectionHelpers.setField(device, "mConfigurations", arrayOf<android.hardware.usb.UsbConfiguration>())
        ReflectionHelpers.setField(device, "mInterfaces", arrayOf<android.hardware.usb.UsbInterface>())
        return device
    }

    private fun shownTexts() = ShadowDialog.getShownDialogs().flatMap { d -> d.window?.decorView?.let { AppScreens.texts(it) }.orEmpty() }

    @Test fun pluggingInAnSdrOffersIt() {
        val device = airspy()
        shadowOf(app.getSystemService(UsbManager::class.java)).addOrUpdateUsbDevice(device, true)
        val i = Intent(
            UsbManager.ACTION_USB_DEVICE_ATTACHED
        ).setClass(app, MainActivity::class.java).putExtra(UsbManager.EXTRA_DEVICE, device)
        ActivityScenario.launch<MainActivity>(i).use {
            AppScreens.idle()
            val texts = shownTexts()
            assertTrue(texts.toString(), texts.any { "Airspy HF+" in it })
        }
    }

    @Test fun anIntentNamingAnSdrThatIsNotPluggedInOffersNothing() {
        // Another app can send the activity this intent; only Android's own device list counts.
        val i = Intent(
            UsbManager.ACTION_USB_DEVICE_ATTACHED
        ).setClass(app, MainActivity::class.java).putExtra(UsbManager.EXTRA_DEVICE, airspy())
        ActivityScenario.launch<MainActivity>(i).use {
            AppScreens.idle()
            val texts = shownTexts()
            assertFalse(texts.toString(), texts.any { "Airspy HF+" in it })
        }
    }

    @Test fun reopenedByTheRadioRightAfterExitItClosesAgain() {
        prefs.edit().putLong(MainActivity.PREF_EXITED_AT, System.currentTimeMillis()).commit()
        val i = Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED).setClass(app, MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(i).use { s ->
            AppScreens.idle()
            assertEquals(androidx.lifecycle.Lifecycle.State.DESTROYED, s.state)
        }
    }

    @Test fun backOnTheFirstScreenKeepsTheAppRunning() = AppScreens.withApp { s ->
        s.onActivity { a -> a.onBackPressedDispatcher.onBackPressed() }
        AppScreens.idle()
        s.onActivity { a -> assertFalse("not closed", a.isFinishing) }
        AppScreens.open(s, R.id.navigation_reports)
        s.onActivity { a -> a.onBackPressedDispatcher.onBackPressed() }
        AppScreens.idle()
        assertEquals(R.id.navigation_traffic, AppScreens.currentDestination(s))
    }

    @Test fun keepScreenOnFollowsTheSetting() = AppScreens.withApp { s ->
        prefs.edit().putBoolean("keep_screen_on", true).commit()
        AppScreens.idle()
        s.onActivity { a -> assertTrue(a.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0) }
        prefs.edit().putBoolean("keep_screen_on", false).commit()
        AppScreens.idle()
        s.onActivity { a -> assertFalse(a.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0) }
    }
}
