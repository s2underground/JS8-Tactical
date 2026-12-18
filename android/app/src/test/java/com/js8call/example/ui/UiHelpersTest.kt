package com.js8call.example.ui

import android.app.Application
import android.content.DialogInterface
import android.content.Intent
import android.hardware.usb.UsbManager
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.js8call.example.MainActivity
import com.js8call.example.interference.InterferenceDetector.Assessment
import com.js8call.example.interference.InterferenceDetector.Kind
import com.js8call.example.interference.InterferenceDetector.Level
import com.js8call.example.service.TxOffsets
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.FakeUsbRadio
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowDialog

/** Small screen helpers: the custom frequency list, the SDR offer, and the interference wording. */
@RunWith(RobolectricTestRunner::class)
class UiHelpersTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)

    @Before fun setUp() {
        AppScreens.resetSingletons()
        FakeUsbRadio.reset()
    }

    @After fun tearDown() {
        FakeUsbRadio.reset()
    }

    private fun latest() = ShadowDialog.getLatestDialog() as AlertDialog
    private fun onActivity(s: ActivityScenario<MainActivity>, block: (MainActivity) -> Unit) {
        s.onActivity(block)
        AppScreens.idle()
    }
    private fun screen(s: ActivityScenario<MainActivity>): Fragment {
        var f: Fragment? = null
        s.onActivity { f = AppScreens.host(it).childFragmentManager.primaryNavigationFragment }
        return f!!
    }

    // ------------------------------------------------------------ custom frequencies

    private fun fill(d: AlertDialog, mhz: String, label: String) {
        val fields = AppScreens.find<TextInputEditText>(d.window!!.decorView)
        fields[0].setText(mhz)
        fields[1].setText(label)
    }

    @Test fun customFrequenciesCanBeAddedEditedAndDeleted() = AppScreens.withApp { s ->
        var changes = 0
        onActivity(s) { CustomFrequencies.manage(it) { changes++ } }
        assertTrue(AppScreens.texts(latest().window!!.decorView).any { it.startsWith("None yet.") })

        AppScreens.press(latest(), DialogInterface.BUTTON_POSITIVE) // Add
        val add = latest()
        fill(add, "abc", "Nope")
        AppScreens.press(add, DialogInterface.BUTTON_POSITIVE)
        assertTrue("stays open on a bad frequency", add.isShowing)
        assertNotNull(AppScreens.find<TextInputLayout>(add.window!!.decorView).first().error)
        fill(add, "7,095", "Local\tNet")
        AppScreens.press(add, DialogInterface.BUTTON_POSITIVE)
        assertEquals(listOf(CustomFrequencies.Entry(7_095_000L, "Local Net")), CustomFrequencies.load(app))
        assertEquals(1, changes)

        // The list opens again, now with the entry; edit it in place.
        AppScreens.choose(latest(), 0)
        val edit = latest()
        assertEquals("7.095", AppScreens.find<TextInputEditText>(edit.window!!.decorView)[0].text.toString())
        fill(edit, "7.1", "GhostNet")
        AppScreens.press(edit, DialogInterface.BUTTON_POSITIVE)
        assertEquals(listOf(CustomFrequencies.Entry(7_100_000L, "GhostNet")), CustomFrequencies.load(app))

        AppScreens.choose(latest(), 0)
        AppScreens.press(latest(), DialogInterface.BUTTON_NEUTRAL) // Delete
        assertEquals(emptyList<CustomFrequencies.Entry>(), CustomFrequencies.load(app))
        assertEquals(3, changes)
    }

    @Test fun aKhzFigureIsTurnedIntoMhzBeforeItIsSaved() = AppScreens.withApp { s ->
        // Issue #124: "7110" went in as 7,110 MHz, and picking it never moved the radio
        onActivity(s) { CustomFrequencies.edit(it, null) {} }
        val add = latest()
        fill(add, "7110", "Local Net")
        AppScreens.press(add, DialogInterface.BUTTON_POSITIVE)
        assertTrue("stays open to show the change", add.isShowing)
        assertEquals("7.11", AppScreens.find<TextInputEditText>(add.window!!.decorView)[0].text.toString())
        assertTrue(AppScreens.find<TextInputLayout>(add.window!!.decorView).first().error.toString().startsWith("7110 looks like kHz"))
        assertEquals(emptyList<CustomFrequencies.Entry>(), CustomFrequencies.load(app))
        AppScreens.press(add, DialogInterface.BUTTON_POSITIVE)
        assertEquals(listOf(CustomFrequencies.Entry(7_110_000L, "Local Net")), CustomFrequencies.load(app))
    }

    @Test fun aFlaggedFigureTypedAgainIsKeptAsMhz() = AppScreens.withApp { s ->
        onActivity(s) { CustomFrequencies.edit(it, null) {} }
        val add = latest()
        fill(add, "1296.5", "23 cm")
        AppScreens.press(add, DialogInterface.BUTTON_POSITIVE)
        assertTrue(add.isShowing)
        fill(add, "1296.5", "23 cm")
        AppScreens.press(add, DialogInterface.BUTTON_POSITIVE)
        assertEquals(listOf(CustomFrequencies.Entry(1_296_500_000L, "23 cm")), CustomFrequencies.load(app))
    }

    @Test fun theOldSingleCustomFrequencyIsCarriedOver() {
        prefs.edit().putString(CustomFrequencies.LEGACY_PREF, "14.0785").commit()
        assertEquals(listOf(CustomFrequencies.Entry(14_078_500L, "")), CustomFrequencies.load(app))
        CustomFrequencies.save(app, CustomFrequencies.load(app))
        assertFalse(prefs.contains(CustomFrequencies.LEGACY_PREF))
        assertEquals("Custom - 14.0785 MHz", CustomFrequencies.bandLabel(CustomFrequencies.load(app).single()))
    }

    // ------------------------------------------------------------ SDR offer

    @Test fun anSdrPluggedInIsOfferedAndTheRadioSetupComesBack() = AppScreens.withApp { s ->
        prefs.edit().putBoolean("rig_control_enabled", true).putString("rig_type", "hamlib")
            .putString(AudioDevices.PREF_SELECTED_NAME, "USB Headset").commit()
        assertNull(SdrOffer.attached(app))
        FakeUsbRadio.plugIn(app, vendorId = 0x03EB, productId = 0x800C)
        val found = SdrOffer.attached(app)!!
        assertEquals("airspy_hf", found.rigType)
        assertFalse(SdrOffer.inUse(app, found))

        var used = 0
        onActivity(s) { SdrOffer.confirm(it, found) { used++ } }
        AppScreens.press(latest(), DialogInterface.BUTTON_POSITIVE)
        assertEquals(1, used)
        assertTrue(SdrOffer.inUse(app, found))
        assertEquals("Airspy HF+", AudioDevices.sdrLabel(app))
        assertNotNull(SdrOffer.previousSetup(app))

        // Already the receiver: no second offer.
        val before = ShadowDialog.getShownDialogs().size
        onActivity(s) { SdrOffer.confirm(it, found) }
        assertEquals(before, ShadowDialog.getShownDialogs().size)

        var back = 0
        onActivity(s) { SdrOffer.confirmBack(it) { back++ } }
        AppScreens.press(latest(), DialogInterface.BUTTON_POSITIVE)
        assertEquals(1, back)
        assertEquals("hamlib", prefs.getString("rig_type", null))
        assertEquals("USB Headset", prefs.getString(AudioDevices.PREF_SELECTED_NAME, null))
        assertNull("nothing left to go back to", SdrOffer.previousSetup(app))
    }

    @Test fun sdrIdsFromAUsbIntent() {
        assertEquals("rtl_sdr", SdrOffer.classify(0x0bda, 0x2838)?.rigType)
        assertNull(SdrOffer.classify(0x10c4, 0xea60))
        assertNull(SdrOffer.fromIntent(app, null))
        // An attach intent with nothing plugged in (as another app could send): no offer
        assertNull(SdrOffer.fromIntent(app, Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED)))
        assertNull(SdrOffer.fromIntent(app, Intent("other")))
        FakeUsbRadio.plugIn(app, 0x0bda, 0x2838, "/dev/bus/usb/001/009")
        assertEquals("rtl_sdr", SdrOffer.fromIntent(app, Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED))?.rigType)
        assertNull(SdrOffer.fromIntent(app, Intent("other")))
    }

    // ------------------------------------------------------------ interference wording

    private fun assessment(level: Level, kinds: Set<Kind>, quiet: Boolean = false, carriers: List<Int> = emptyList()) = Assessment(
        dialHz = 7_078_000L, level = level, kinds = kinds, noiseAboveDb = 14f, carriersHz = carriers,
        residentCarriersHz = listOf(600), humHz = listOf(120), decodesQuiet = quiet, snrDropDb = 6f,
        sinceMs = System.currentTimeMillis() - 60_000L, baselineReady = false
    )

    @Test fun interferenceIsDescribedShortAndInFull() {
        val a = assessment(Level.LIKELY, setOf(Kind.NOISE, Kind.CARRIER, Kind.SWEEP, Kind.PULSE), carriers = listOf(1500, 1800))
        val short = InterferenceUi.short(app, a)
        assertTrue(short, "noise +14 dB" in short && "1500/1800" in short)
        val details = InterferenceUi.details(app, a)
        assertTrue(details, details.lines().count { it.startsWith("• ") } >= 6)
        val quiet = InterferenceUi.short(app, assessment(Level.POSSIBLE, setOf(Kind.NOISE), quiet = true))
        assertFalse("quiet replaces weaker", quiet.contains("6"))
        assertTrue(InterferenceUi.details(app, assessment(Level.POSSIBLE, setOf(Kind.CARRIER), carriers = listOf(900))).isNotBlank())
    }

    @Test fun aJamReportIsFilledFromTheMeasurement() {
        val p = InterferenceUi.jamPrefill(assessment(Level.LIKELY, setOf(Kind.NOISE, Kind.CARRIER), quiet = true, carriers = listOf(1500)))
        assertEquals("CARRIER", p["Y"])
        assertEquals("14DB OVER NORMAL", p["S"])
        assertEquals("DENIED", p["E"])
        assertEquals("CARRIER 1500HZ", p["N"])
        assertEquals("DEGRADED", InterferenceUi.jamPrefill(assessment(Level.LIKELY, setOf(Kind.PULSE)))["E"])
    }

    @Test fun theComposeBarWarnsOnlyWhenItMatters() {
        assertNull(InterferenceUi.warning(app, null))
        assertNull(InterferenceUi.warning(app, assessment(Level.NONE, emptySet())))
        assertTrue(InterferenceUi.warning(app, assessment(Level.LIKELY, setOf(Kind.NOISE)))!!.contains("Interference here"))
        TxOffsets.setTxOffset(app, 1500f)
        assertTrue(
            InterferenceUi.warning(app, assessment(Level.POSSIBLE, setOf(Kind.CARRIER), carriers = listOf(1520)))!!.contains("1500 Hz")
        )
        assertNull(InterferenceUi.warning(app, assessment(Level.POSSIBLE, setOf(Kind.CARRIER), carriers = listOf(2400))))
        prefs.edit().putBoolean("interference_warn_tx", false).commit()
        assertNull(InterferenceUi.warning(app, assessment(Level.LIKELY, setOf(Kind.NOISE))))
    }

    @Test fun theDetailsDialogOffersAReport() = AppScreens.withApp { s ->
        var reported = 0
        InterferenceUi.showDetails(screen(s), assessment(Level.LIKELY, setOf(Kind.NOISE)), onReport = { reported++ })
        AppScreens.idle()
        assertTrue(AppScreens.find<TextView>(latest().window!!.decorView).any { it.text.contains("7078") })
        AppScreens.press(latest(), DialogInterface.BUTTON_POSITIVE)
        assertEquals(1, reported)
        InterferenceUi.showDetails(screen(s), assessment(Level.POSSIBLE, setOf(Kind.CARRIER), carriers = listOf(900)), onReport = null)
        AppScreens.idle()
        assertNull(latest().getButton(DialogInterface.BUTTON_POSITIVE)?.takeIf { it.visibility == android.view.View.VISIBLE })
    }
}
