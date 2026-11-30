package com.js8call.example.ui.traffic

import android.Manifest
import android.app.Application
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.textfield.TextInputLayout
import com.js8call.example.MainActivity
import com.js8call.example.R
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.FakeJS8Engine
import com.js8call.example.testing.ShadowJS8Native
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The pop-up report writer: fields, live preview, airtime, position and what it hands back. */
@RunWith(RobolectricTestRunner::class)
@Config(instrumentedPackages = ["com.js8call.core"], shadows = [ShadowJS8Native::class, FakeJS8Engine::class])
class ReportWriterSheetTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)
    private val results = mutableListOf<Bundle>()

    @Before fun setUp() {
        AppScreens.resetSingletons()
        prefs.edit().putString("callsign", "N0CALL").putString("grid", "FN31").commit()
    }

    private fun open(
        s: ActivityScenario<MainActivity>,
        type: String,
        target: String? = null,
        prefill: Map<String, String> = emptyMap()
    ): ReportWriterSheet? {
        var sheet: ReportWriterSheet? = null
        s.onActivity { a ->
            a.supportFragmentManager.setFragmentResultListener(ReportWriterSheet.RESULT_KEY, a) { _, b -> results += b }
            ReportWriterSheet.newInstance(type, target, prefill).show(a.supportFragmentManager, ReportWriterSheet.TAG)
        }
        AppScreens.idle()
        s.onActivity { a -> sheet = a.supportFragmentManager.findFragmentByTag(ReportWriterSheet.TAG) as? ReportWriterSheet }
        return sheet
    }

    private fun root(sheet: ReportWriterSheet): View = sheet.requireDialog().window!!.decorView
    private fun preview(sheet: ReportWriterSheet) = sheet.requireView().findViewById<TextView>(R.id.report_preview).text.toString()
    private fun airtime(sheet: ReportWriterSheet) = sheet.requireView().findViewById<TextView>(R.id.report_airtime).text.toString()
    private fun field(sheet: ReportWriterSheet, label: String) =
        AppScreens.find<TextInputLayout>(root(sheet)).first { it.hint == label }.editText!!
    private fun chip(sheet: ReportWriterSheet, text: String) = AppScreens.find<Chip>(root(sheet)).first { it.text == text }
    private fun button(sheet: ReportWriterSheet, text: String) = AppScreens.find<MaterialButton>(root(sheet)).first { it.text == text }
    private fun click(v: View) {
        v.performClick()
        AppScreens.idle()
    }

    @Test fun aCheckInIsBuiltFromItsFieldsAndSent() = AppScreens.withApp { s ->
        val sheet = open(s, "CHECKIN", target = "KN4XYZ")!!
        val v = sheet.requireView()
        assertEquals("CHECKIN", v.findViewById<TextView>(R.id.report_badge).text)
        assertTrue(v.findViewById<TextView>(R.id.report_to).text.contains("KN4XYZ"))
        assertEquals("#CHECKIN", preview(sheet))
        click(chip(sheet, "GOOD"))
        field(sheet, "Note").setText("all # well")
        AppScreens.idle()
        assertEquals("#CHECKIN S:GOOD N:ALL WELL", preview(sheet))
        assertTrue(airtime(sheet), airtime(sheet).contains("frames"))
        // Unticking the choice takes it back out.
        click(chip(sheet, "GOOD"))
        assertEquals("#CHECKIN N:ALL WELL", preview(sheet))
        click(chip(sheet, "NEED"))
        click(v.findViewById(R.id.report_send))
        assertEquals("#CHECKIN S:NEED N:ALL WELL", results.single().getString(ReportWriterSheet.ARG_LINE))
        assertTrue(results.single().getBoolean(ReportWriterSheet.ARG_SEND))
    }

    @Test fun anEmptyReportIsNotSentButCanBeEdited() = AppScreens.withApp { s ->
        val sheet = open(s, "CHECKIN")!!
        assertTrue(sheet.requireView().findViewById<TextView>(R.id.report_to).text.contains("everyone"))
        click(sheet.requireView().findViewById(R.id.report_send))
        assertTrue("held back", results.isEmpty())
        click(sheet.requireView().findViewById(R.id.report_edit))
        assertEquals("#CHECKIN", results.single().getString(ReportWriterSheet.ARG_LINE))
        assertFalse(results.single().getBoolean(ReportWriterSheet.ARG_SEND))
    }

    @Test fun timeFieldsStartAtNow() = AppScreens.withApp { s ->
        val sheet = open(s, "POSREP")!!
        val t = field(sheet, "Time")
        assertTrue(t.text.toString(), t.text.matches(Regex("\\d{6}Z")))
        t.setText("")
        click(button(sheet, "Now"))
        assertTrue(t.text.matches(Regex("\\d{6}Z")))
        assertTrue(preview(sheet), preview(sheet).startsWith("#POSREP T:"))
    }

    @Test fun myPositionUsesTheFixAtTheChosenPrecision() = AppScreens.withApp { s ->
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        shadowOf(lm).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        shadowOf(lm).simulateLocation(
            Location(LocationManager.GPS_PROVIDER).apply {
                latitude = 36.1627
                longitude = -86.7816
                time = System.currentTimeMillis()
            }
        )
        val sheet = open(s, "POSREP")!!
        click(button(sheet, "My position"))
        val mgrs = field(sheet, "Location").text.toString()
        assertTrue(mgrs, mgrs.matches(Regex("16S [A-Z]{2} \\d{2} \\d{2}")))
        click(chip(sheet, "Grid"))
        assertEquals(0, prefs.getInt("report_location_precision", -1))
        click(button(sheet, "My position"))
        assertEquals("EM66OD", field(sheet, "Location").text.toString())
    }

    @Test fun withoutAFixTheGridIsUsed() = AppScreens.withApp { s ->
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val sheet = open(s, "SITREP")!!
        click(button(sheet, "My position"))
        assertEquals("FN31", field(sheet, "Location").text.toString())
    }

    @Test fun withoutAFixOrAGridTheFieldStaysEmpty() = AppScreens.withApp { s ->
        prefs.edit().putString("grid", "").commit()
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val sheet = open(s, "SITREP")!!
        click(button(sheet, "My position"))
        assertEquals("", field(sheet, "Location").text.toString())
    }

    @Test fun valuesHandedInAreFilledIn() = AppScreens.withApp { s ->
        val sheet = open(s, "JAM", prefill = mapOf("Y" to "CARRIER", "S" to "S9", "Z" to "unknown field"))!!
        assertTrue(chip(sheet, "CARRIER").isChecked)
        assertEquals("S9", field(sheet, "Strength").text.toString())
        assertTrue(preview(sheet), preview(sheet).contains("Y:CARRIER") && preview(sheet).contains("S:S9"))
    }

    @Test fun anUnknownReportTypeClosesAtOnce() = AppScreens.withApp { s ->
        val sheet = open(s, "NOPE")
        assertTrue(sheet == null || !sheet.isAdded || sheet.dialog?.isShowing != true)
        assertNull(results.firstOrNull())
    }
}
