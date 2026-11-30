package com.js8call.example.ui

import android.app.Application
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.service.JS8EngineService
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.FakeUsbRadio
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers

/** The audio input list, the saved choice and the picker. */
@RunWith(RobolectricTestRunner::class)
class AudioDevicesTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)
    private val audio get() = shadowOf(app.getSystemService(Context.AUDIO_SERVICE) as AudioManager)

    @Before fun setUp() {
        AppScreens.resetSingletons()
        FakeUsbRadio.reset()
    }

    @After fun tearDown() {
        FakeUsbRadio.reset()
    }

    private fun input(id: Int, type: Int, product: String, source: Boolean = true): AudioDeviceInfo {
        val d = AudioDeviceInfoBuilder.newBuilder().setType(type).build()
        val port = ReflectionHelpers.getField<Any>(d, "mPort")
        ReflectionHelpers.setField(port, "mRole", if (source) 1 else 2)
        ReflectionHelpers.setField(port, "mName", product)
        ReflectionHelpers.setField(port, "mSamplingRates", intArrayOf(48000))
        ReflectionHelpers.setField(port, "mChannelMasks", intArrayOf(AudioFormat.CHANNEL_IN_MONO))
        ReflectionHelpers.setField(port, "mChannelIndexMasks", intArrayOf())
        ReflectionHelpers.setField(port, "mFormats", intArrayOf(AudioFormat.ENCODING_PCM_16BIT))
        ReflectionHelpers.setField(ReflectionHelpers.getField<Any>(port, "mHandle"), "mId", id)
        return d
    }

    // Two inputs with the same name (Robolectric's builder only knows output types, so wired headsets
    // stand in for a tablet's two built-in microphones) and a phone-call input that is never offered.
    private val tablet = listOf(
        input(19, AudioDeviceInfo.TYPE_WIRED_HEADSET, "SM-X356B"),
        input(20, AudioDeviceInfo.TYPE_TELEPHONY, "SM-X356B"),
        input(21, AudioDeviceInfo.TYPE_WIRED_HEADSET, "SM-X356B")
    )
    private val radio = input(1258, AudioDeviceInfo.TYPE_USB_HEADSET, "USB-Audio - USB PnP Sound Device")

    @Test fun theInputsOfferedAndTheirNames() {
        audio.setInputDevices(
            tablet + radio + input(30, AudioDeviceInfo.TYPE_USB_DEVICE, "Sink only", source = false) +
                input(31, AudioDeviceInfo.TYPE_HDMI, "Odd card")
        )
        val names = AudioDevices.list(app).map { it.name }
        assertEquals(listOf("Wired Headset (1)", "Wired Headset (2)", "USB Headset", "Odd card (type 9)"), names)
    }

    @Test fun noInputsAtAllStillOffersTheDefault() {
        audio.setInputDevices(emptyList())
        assertEquals(listOf("Default Microphone"), AudioDevices.list(app).map { it.name })
    }

    @Test fun radiosThatBringTheirOwnAudioReplaceTheList() {
        prefs.edit().putBoolean("rig_control_enabled", true).putString("rig_type", "btech_uvpro").commit()
        assertEquals(JS8EngineService.UVPRO_AUDIO_ID, AudioDevices.list(app).single().id)
        prefs.edit().putString("rig_type", "rtl_sdr").commit()
        assertEquals("RTL-SDR", AudioDevices.list(app).single().name)
        assertTrue(AudioDevices.usesRtlSdr(app))
        prefs.edit().putString("rig_type", "trusdx_serial").commit()
        assertTrue(AudioDevices.usesSerialAudio(app))
        assertEquals(2, AudioDevices.list(app).size)
    }

    @Test fun aUsbCardThatComesBackWithANewIdIsFoundByName() {
        audio.setInputDevices(tablet + radio)
        AudioDevices.select(app, AudioDevices.Device(1258, "USB Headset"), engineRunning = false)
        assertEquals("USB Headset", AudioDevices.selectedName(app))
        audio.setInputDevices(tablet + input(1301, AudioDeviceInfo.TYPE_USB_HEADSET, "USB-Audio - USB PnP Sound Device"))
        assertEquals(1301, AudioDevices.selected(app).id)
        assertNull(AudioDevices.missingSaved(app))
        audio.setInputDevices(tablet)
        assertEquals("USB Headset", AudioDevices.missingSaved(app))
        assertEquals("falls back to the first input", 19, AudioDevices.selected(app).id)
    }

    @Test fun choosingWhileRunningMovesTheLiveCapture() {
        audio.setInputDevices(tablet + radio)
        assertFalse(AudioDevices.select(app, AudioDevices.Device(19, "Wired Headset (1)"), engineRunning = false))
        assertNull(shadowOf(app).nextStartedService)
        assertTrue(AudioDevices.select(app, AudioDevices.Device(1258, "USB Headset"), engineRunning = true))
        val i = shadowOf(app).nextStartedService
        assertEquals(JS8EngineService.ACTION_SWITCH_AUDIO_DEVICE, i.action)
        assertEquals(1258, i.getIntExtra(JS8EngineService.EXTRA_AUDIO_DEVICE_ID, 0))
    }

    @Test fun thePickerStoresTheChoiceAndOffersAnSdr() = AppScreens.withApp { s ->
        audio.setInputDevices(tablet + radio)
        val chosen = mutableListOf<String>()
        s.onActivity { a -> AudioDevices.showPicker(a, engineRunning = false) { chosen += it.name } }
        AppScreens.idle()
        AppScreens.choose(AppScreens.dialog(), 2)
        assertEquals(listOf("USB Headset"), chosen)
        assertEquals(1258, prefs.getInt(AudioDevices.PREF_SELECTED_ID_KEY, 0))

        FakeUsbRadio.plugIn(app, vendorId = 0x03EB, productId = 0x800C)
        s.onActivity { a -> AudioDevices.showPicker(a, engineRunning = false) { chosen += it.name } }
        AppScreens.idle()
        val picker = AppScreens.dialog()
        assertEquals(4, picker.listView.adapter.count)
        val shown = ShadowDialog.getShownDialogs().size
        AppScreens.choose(picker, 3)
        assertEquals("the SDR offer opens", shown + 1, ShadowDialog.getShownDialogs().size)
    }

    @Test fun theDiagnosticsListEverything() {
        audio.setInputDevices(tablet + radio)
        val d = AudioDevices.diagnostics(app)
        assertTrue(
            d,
            d.contains("id 1258 USB_HEADSET \"USB-Audio - USB PnP Sound Device\" offered as: USB Headset · rates 48000 · channels 1")
        )
        assertTrue(d, d.contains("offered as: (not offered)"))
        assertTrue(d, d.contains("USB devices:\n  (none attached)"))
        assertTrue(d, d.contains("USB serial ports found:"))
        FakeUsbRadio.plugIn(app)
        assertTrue(AudioDevices.diagnostics(app).contains("10c4:ea60"))
    }
}
