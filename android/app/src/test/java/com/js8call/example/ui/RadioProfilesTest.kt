package com.js8call.example.ui

import android.app.Application
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.service.JS8EngineService
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.FakeUsbRadio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Saved radio setups: what they keep, what switching writes, and which radio a plug-in matches. */
@RunWith(RobolectricTestRunner::class)
class RadioProfilesTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)

    @Before fun setUp() {
        AppScreens.resetSingletons()
        prefs.edit { clear() }
    }

    private fun x6200Setup() = prefs.edit {
        putBoolean("rig_control_enabled", true)
        putString("rig_type", "hamlib_usb")
        putString("rig_hamlib_model", "3091")
        putString("rig_serial_baud", "19200")
        putString("transmit_mode", "usb_data")
        putBoolean("tx_boost_enabled", false)
        putFloat("station_power_w", 8f)
        putString(AudioDevices.PREF_SELECTED_NAME, "USB Headset")
        putInt(AudioDevices.PREF_SELECTED_ID_KEY, 1639)
        putString("callsign", "KX4ME")
    }

    private fun g90Setup() = prefs.edit {
        putBoolean("rig_control_enabled", true)
        putString("rig_type", "hamlib_usb")
        putString("rig_hamlib_model", "3088")
        putString("rig_serial_baud", "19200")
        putString("transmit_mode", "usb")
        putBoolean("tx_boost_enabled", true)
        putFloat("station_power_w", 20f)
        remove(AudioDevices.PREF_SELECTED_NAME)
    }

    @Test
    fun aProfileKeepsTheRadioSettingsWithTheirTypes() {
        x6200Setup()
        val p = RadioProfiles.saveNew(prefs, "X6200", volume = 7, usb = listOf("0d8c:0012", "1a86:55d2"))
        val back = RadioProfiles.load(prefs).single()
        assertEquals(p, back)
        assertEquals(true, back.settings["rig_control_enabled"])
        assertEquals("3091", back.settings["rig_hamlib_model"])
        assertEquals(8f, back.settings["station_power_w"])
        assertEquals(1639, back.settings[AudioDevices.PREF_SELECTED_ID_KEY])
        assertEquals(7, back.volume)
        assertEquals(p.id, prefs.getString(RadioProfiles.PREF_ACTIVE, null))
    }

    @Test
    fun theCallsignAndOtherNonRadioSettingsStayOut() {
        x6200Setup()
        val p = RadioProfiles.saveNew(prefs, "X6200", null, emptyList())
        assertFalse(p.settings.containsKey("callsign"))
    }

    @Test
    fun switchingWritesTheProfileAndClearsWhatItDidNotHave() {
        g90Setup()
        val g90 = RadioProfiles.saveNew(prefs, "G90", 4, listOf("0d8c:0012", "10c4:ea60"))
        x6200Setup()
        RadioProfiles.saveNew(prefs, "X6200", 7, listOf("0d8c:0012", "1a86:55d2"))

        RadioProfiles.apply(prefs, g90)

        assertEquals("3088", prefs.getString("rig_hamlib_model", null))
        assertEquals("usb", prefs.getString("transmit_mode", null))
        assertTrue(prefs.getBoolean("tx_boost_enabled", false))
        assertEquals(20f, prefs.getFloat("station_power_w", 0f))
        // The G90 profile had no audio device name: back to the default
        assertNull(prefs.getString(AudioDevices.PREF_SELECTED_NAME, null))
        // A USB sound card is found again by name
        assertEquals(Int.MIN_VALUE, prefs.getInt(AudioDevices.PREF_SELECTED_ID_KEY, 0))
        assertEquals("KX4ME", prefs.getString("callsign", null))
        assertEquals(g90.id, prefs.getString(RadioProfiles.PREF_ACTIVE, null))
        assertFalse(RadioProfiles.changedSince(prefs, g90))
    }

    @Test
    fun anSdrKeepsItsFixedAudioId() {
        prefs.edit {
            putString("rig_type", "rtl_sdr")
            putInt(AudioDevices.PREF_SELECTED_ID_KEY, JS8EngineService.RTLSDR_AUDIO_ID)
        }
        val sdr = RadioProfiles.saveNew(prefs, "RTL-SDR", null, listOf("0bda:2838"))
        prefs.edit { putInt(AudioDevices.PREF_SELECTED_ID_KEY, 5) }
        RadioProfiles.apply(prefs, sdr)
        assertEquals(JS8EngineService.RTLSDR_AUDIO_ID, prefs.getInt(AudioDevices.PREF_SELECTED_ID_KEY, 0))
    }

    @Test
    fun aChangeAfterSavingShows() {
        x6200Setup()
        val p = RadioProfiles.saveNew(prefs, "X6200", 7, emptyList())
        assertFalse(RadioProfiles.changedSince(prefs, p))
        // A new audio ID after a re-plug is not a change
        prefs.edit { putInt(AudioDevices.PREF_SELECTED_ID_KEY, 1700) }
        assertFalse(RadioProfiles.changedSince(prefs, p))
        prefs.edit { putBoolean("tx_boost_enabled", true) }
        assertTrue(RadioProfiles.changedSince(prefs, p))
        RadioProfiles.update(prefs, p.id, 9, emptyList())
        val updated = RadioProfiles.load(prefs).single()
        assertFalse(RadioProfiles.changedSince(prefs, updated))
        assertEquals("X6200", updated.name)
        assertEquals(9, updated.volume)
    }

    @Test
    fun renameAndDelete() {
        x6200Setup()
        val p = RadioProfiles.saveNew(prefs, "X6200", null, emptyList())
        RadioProfiles.rename(prefs, p.id, "  Portable X6200 ")
        assertEquals("Portable X6200", RadioProfiles.load(prefs).single().name)
        RadioProfiles.delete(prefs, p.id)
        assertTrue(RadioProfiles.load(prefs).isEmpty())
        assertNull(prefs.getString(RadioProfiles.PREF_ACTIVE, null))
        // Deleting a profile leaves the settings in use alone
        assertEquals("3091", prefs.getString("rig_hamlib_model", null))
    }

    @Test
    fun aPlugInMatchesTheProfileWhoseDevicesAreAllThere() {
        fun p(name: String, vararg usb: String) = RadioProfiles.Profile(name, name, emptyMap(), null, usb.toList())
        val x6200 = p("X6200", "0d8c:0012", "1a86:55d2")
        val g90 = p("G90", "0d8c:0012", "10c4:ea60")
        val bluetooth = p("UV-Pro")
        val list = listOf(x6200, g90, bluetooth)

        assertEquals(listOf(x6200), RadioProfiles.matching(list, setOf("0d8c:0012", "1a86:55d2")))
        assertEquals(listOf(g90), RadioProfiles.matching(list, setOf("10c4:ea60", "0d8c:0012", "046d:c52b")))
        // Only the sound chip, which both share: neither radio is all there
        assertTrue(RadioProfiles.matching(list, setOf("0d8c:0012")).isEmpty())
        // A profile saved with no USB device never matches
        assertTrue(RadioProfiles.matching(list, emptySet()).isEmpty())
        // Two radios on the same chips: both offered
        val x6100 = p("X6100", "0d8c:0012", "1a86:55d2")
        assertEquals(listOf(x6200, x6100), RadioProfiles.matching(list + x6100, setOf("0d8c:0012", "1a86:55d2")))
    }

    @Test
    fun theAttachedDevicesAreListedAsIds() {
        FakeUsbRadio.plugIn(app, 0x1a86, 0x55d2, "/dev/bus/usb/001/004")
        FakeUsbRadio.plugIn(app, 0x0d8c, 0x0012, "/dev/bus/usb/001/005")
        assertEquals(listOf("0d8c:0012", "1a86:55d2"), RadioProfiles.attachedUsb(app))
    }

    @Test
    fun aDamagedListReadsAsEmpty() {
        prefs.edit { putString("radio_profiles", "{not json") }
        assertTrue(RadioProfiles.load(prefs).isEmpty())
    }
}
