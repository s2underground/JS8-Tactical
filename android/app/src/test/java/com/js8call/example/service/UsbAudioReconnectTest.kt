package com.js8call.example.service

import android.Manifest
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Looper
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.AppBroadcasts
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.FakeJS8Engine
import com.js8call.example.testing.ShadowJS8Native
import com.js8call.example.util.quietly
import java.io.File
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowAudioManager
import org.robolectric.util.ReflectionHelpers

/**
 * The radio's USB sound card dropping off and coming back, on the real engine service over
 * [FakeJS8Engine]: the receiver should restart on its own, and the dropout log should say what
 * happened either way.
 */
@RunWith(RobolectricTestRunner::class)
@Config(instrumentedPackages = ["com.js8call.core"], shadows = [ShadowJS8Native::class, FakeJS8Engine::class])
class UsbAudioReconnectTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)
    private val heard = CopyOnWriteArrayList<Intent>()
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            heard += intent
        }
    }
    private lateinit var service: ServiceController<JS8EngineService>
    private lateinit var audio: ShadowAudioManager

    private val radio = usbInput(1258, AudioDeviceInfo.TYPE_USB_HEADSET, PRODUCT)

    @Before fun setUp() {
        AppScreens.resetSingletons()
        FakeJS8Engine.reset()
        File(app.filesDir, "usb-dropouts.txt").delete()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        prefs.edit().putString("callsign", "N0CALL").putString("grid", "FN31").commit()
        AppBroadcasts.register(
            app,
            receiver,
            IntentFilter(JS8EngineService.ACTION_ENGINE_STATE).apply {
                addAction(JS8EngineService.ACTION_ERROR)
            }
        )
        service = Robolectric.buildService(JS8EngineService::class.java).create()
        audio = shadowOf(service.get().getSystemService(Context.AUDIO_SERVICE) as AudioManager)
        audio.setInputDevices(listOf(radio))
    }

    @After fun tearDown() {
        FakeJS8Engine.reset()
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
            Thread.sleep(20)
            t += 50
        }
        return done()
    }

    private fun states() = heard.map {
        it.getStringExtra(JS8EngineService.EXTRA_STATE)
            ?: "error: " + it.getStringExtra(JS8EngineService.EXTRA_ERROR_MESSAGE)
    }
    private fun log() = UsbDropouts.text(app)

    private fun startOnTheRadio() {
        command(JS8EngineService.ACTION_START) { putExtra(JS8EngineService.EXTRA_AUDIO_DEVICE_ID, radio.id) }
        assertTrue("running: ${states()}", settle(5_000) { JS8EngineService.STATE_RUNNING in states() })
    }

    /** Pulls the sound card; returns once the receiver has stopped. */
    private fun pull(device: AudioDeviceInfo = radio) {
        heard.clear()
        audio.removeInputDevice(device, true)
        assertTrue("stopped: ${states()}", settle { JS8EngineService.STATE_STOPPED in states() })
        assertTrue(log(), "USB Headset removed" in log())
        heard.clear()
    }

    private fun runningAgain(ms: Long = 8_000) = settle(ms) { JS8EngineService.STATE_RUNNING in states() }

    @Test fun theSameDeviceBackRestartsTheReceiver() {
        startOnTheRadio()
        pull()
        val back = usbInput(1301, AudioDeviceInfo.TYPE_USB_HEADSET, PRODUCT)
        audio.addInputDevice(back, true)
        assertTrue("restarted: ${states()}\n${log()}", runningAgain())
        assertTrue(log(), "USB Headset back after" in log())
        assertTrue(log(), "came back · receiver restarted automatically" in log())
        assertEquals(1301, prefs.getInt("last_audio_device_id", -1))
    }

    @Test fun theSoundCardBackUnderAnotherUsbTypeIsKnownByItsProductName() {
        startOnTheRadio()
        pull()
        // Same C-Media card, now reported as a plain USB device (offered by its product name).
        audio.addInputDevice(usbInput(1302, AudioDeviceInfo.TYPE_USB_DEVICE, PRODUCT), true)
        assertTrue("restarted: ${states()}\n${log()}", runningAgain())
        assertTrue(log(), "$PRODUCT back after" in log() && "(was USB Headset)" in log())
        assertTrue(log(), "came back · receiver restarted automatically" in log())
    }

    @Test fun anotherUsbSoundCardIsNotTakenForTheRadioButIsLogged() {
        startOnTheRadio()
        pull()
        audio.addInputDevice(usbInput(77, AudioDeviceInfo.TYPE_USB_DEVICE, "Other Card"), true)
        assertFalse("must not restart on another card", runningAgain(5_000))
        assertTrue(log(), "USB audio input appeared: Other Card · not taken as USB Headset" in log())
    }

    @Test fun anOldReceiverStuckStoppingNoLongerKeepsTheNewOneOff() {
        startOnTheRadio()
        // Stopping the dead card's stream never returns, as AAudio can do on a vanished USB device.
        FakeJS8Engine.stopHang = CountDownLatch(1)
        pull()
        // ...and has been stuck for longer than a start waits for it.
        ReflectionHelpers.setField(service.get(), "engineStoppingSinceMs", System.currentTimeMillis() - 20_000L)
        audio.addInputDevice(usbInput(1303, AudioDeviceInfo.TYPE_USB_HEADSET, PRODUCT), true)
        assertTrue("restarted: ${states()}\n${log()}", runningAgain())
        assertTrue(log(), "audio was still stopping after" in log())
        assertTrue(log(), "came back · receiver restarted automatically" in log())
    }

    @Test fun aDeviceThatNeverComesBackIsLoggedWhenTheServiceGivesUp() {
        startOnTheRadio()
        pull()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(11))
        settle(500)
        assertTrue(log(), "USB Headset not back within 10 min · receiver stopped" in log())
    }

    @Test fun startingByHandWhileWaitingIsLogged() {
        startOnTheRadio()
        pull()
        audio.setInputDevices(listOf(usbInput(19, AudioDeviceInfo.TYPE_BUILTIN_MIC, "SM-X356B")))
        command(JS8EngineService.ACTION_START) { putExtra(JS8EngineService.EXTRA_AUDIO_DEVICE_ID, 19) }
        assertTrue(log(), "receiver started by hand while waiting for USB Headset" in log())
        assertFalse(log(), "came back · receiver restarted automatically" in log())
    }

    private companion object {
        const val PRODUCT = "USB-Audio - USB PnP Sound Device"

        /** An input as Android reports it: Robolectric's builder sets only the type, so the rest by reflection. */
        fun usbInput(id: Int, type: Int, product: String): AudioDeviceInfo {
            val d = AudioDeviceInfoBuilder.newBuilder().setType(type).build()
            val port = ReflectionHelpers.getField<Any>(d, "mPort")
            ReflectionHelpers.setField(port, "mRole", 1) // AudioPort.ROLE_SOURCE
            ReflectionHelpers.setField(port, "mName", product)
            // A mono 48 kHz input like the C-Media card; capture reads these.
            ReflectionHelpers.setField(port, "mSamplingRates", intArrayOf(48000, 44100))
            ReflectionHelpers.setField(port, "mChannelMasks", intArrayOf(AudioFormat.CHANNEL_IN_MONO))
            ReflectionHelpers.setField(port, "mChannelIndexMasks", intArrayOf())
            ReflectionHelpers.setField(port, "mFormats", intArrayOf(AudioFormat.ENCODING_PCM_16BIT))
            ReflectionHelpers.setField(ReflectionHelpers.getField<Any>(port, "mHandle"), "mId", id)
            return d
        }
    }
}
