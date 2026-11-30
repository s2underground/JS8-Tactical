package com.js8call.example.ui.prop

import android.app.Application
import android.content.DialogInterface.BUTTON_NEGATIVE
import android.content.DialogInterface.BUTTON_NEUTRAL
import android.content.DialogInterface.BUTTON_POSITIVE
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.js8call.example.MainActivity
import com.js8call.example.R
import com.js8call.example.prop.Antenna
import com.js8call.example.prop.Band
import com.js8call.example.prop.StationProfile
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.choose
import com.js8call.example.testing.AppScreens.dialog
import com.js8call.example.testing.AppScreens.find
import com.js8call.example.testing.AppScreens.idle
import com.js8call.example.testing.AppScreens.press
import com.js8call.example.testing.ShadowMapLibre
import com.js8call.example.testing.ShadowMapView
import com.js8call.example.testing.ShadowOfflineManager
import com.js8call.example.ui.traffic.TrafficViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Propagation screen around its map (the map itself is a stand-in: see MapLibreShadows). */
@RunWith(RobolectricTestRunner::class)
@Config(
    instrumentedPackages = ["org.maplibre.android"],
    shadows = [ShadowMapLibre::class, ShadowMapView::class, ShadowOfflineManager::class]
)
class PropScreenTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)

    @Before fun clean() = AppScreens.resetSingletons()

    private fun prop(block: (ActivityScenario<MainActivity>, View) -> Unit) {
        // Space weather as if just fetched, so the screen doesn't go to NOAA over the network (it
        // refreshes data over 3 hours old). The far-future time can't read as old on the app's clock.
        prefs.edit().putString("callsign", "N0CALL").putString("grid", "FN31")
            .putFloat("swx_sfi", 120f).putFloat("swx_k", 2f).putString("swx_source", "NOAA")
            .putLong("swx_updated", Long.MAX_VALUE / 4).commit()
        AppScreens.withApp { s ->
            TrafficViewModel.of(app).loadDemo()
            idle()
            block(s, AppScreens.open(s, R.id.navigation_propagation).requireView())
        }
    }

    @Test fun bandChipsPickTheBand() = prop { _, v ->
        val group = v.findViewById<ChipGroup>(R.id.prop_bands)
        val b20 = find<Chip>(group).first { it.tag == Band.B20 }
        b20.performClick()
        idle()
        assertTrue(b20.isChecked)
        assertEquals("B20", prefs.getString("prop_band", null))
        val b80 = find<Chip>(group).first { it.tag == Band.B80 }
        b80.performClick()
        assertEquals("B80", prefs.getString("prop_band", null))
    }

    @Test fun sliderLooksAhead() = prop { _, v ->
        val time = v.findViewById<android.widget.TextView>(R.id.prop_time)
        val now = time.text.toString()
        v.findViewById<Slider>(R.id.prop_slider).value = 6f
        idle()
        assertNotEquals(now, time.text.toString())
        assertTrue(time.text.toString(), "6" in time.text)
    }

    @Test fun layerChipsAndChartToggle() = prop { _, v ->
        v.findViewById<Chip>(R.id.prop_show_predicted).apply {
            isChecked = false
            isChecked = true
        }
        v.findViewById<Chip>(R.id.prop_show_heard).apply {
            isChecked = false
            isChecked = true
        }
        val card = v.findViewById<View>(R.id.prop_chart_card)
        val open = card.visibility == View.VISIBLE
        v.findViewById<MaterialButton>(R.id.prop_chart_toggle).performClick()
        assertEquals(!open, card.visibility == View.VISIBLE)
        assertEquals(!open, prefs.getBoolean("prop_chart_open", open))
    }

    @Test fun chartDrawsAndATapPicksThatBand() = prop { _, v ->
        val chart = v.findViewById<StoplightView>(R.id.prop_chart)
        assertTrue("chart has rows", AppScreens.idleUntil(20_000) { chart.rows.isNotEmpty() })
        chart.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        chart.layout(0, 0, chart.measuredWidth, chart.measuredHeight)
        chart.draw(Canvas(Bitmap.createBitmap(chart.measuredWidth, chart.measuredHeight, Bitmap.Config.ARGB_8888)))
        // Tap the last row.
        val d = chart.resources.displayMetrics.density
        val y = 20 * d + (chart.rows.size - 0.5f) * 26 * d
        val t = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            chart.dispatchTouchEvent(MotionEvent.obtain(t, t, action, 100 * d, y, 0))
        }
        idle()
        val want = chart.rows.last().band
        assertTrue(find<Chip>(v.findViewById(R.id.prop_bands)).first { it.tag == want }.isChecked)
    }

    @Test fun stationDialogSavesPowerAndAntenna() = prop { _, v ->
        v.findViewById<Chip>(R.id.prop_station).performClick()
        idle()
        val d = dialog()
        val box = d.window!!.decorView
        find<TextInputEditText>(box).single().setText("50")
        val ant = Antenna.entries.last()
        find<Chip>(box).first { it.tag == ant }.isChecked = true
        press(d, BUTTON_POSITIVE)
        val saved = StationProfile.load(app)
        assertEquals(50.0, saved.powerW, 0.0)
        assertEquals(ant, saved.antenna)
        assertTrue(v.findViewById<Chip>(R.id.prop_station).text.toString().startsWith("50"))
    }

    @Test fun stationResetClearsWhatWasLearned() = prop { _, v ->
        val store = TrafficViewModel.of(app).observationStore
        v.findViewById<Chip>(R.id.prop_station).performClick()
        idle()
        press(dialog(), BUTTON_NEUTRAL)
        press(dialog(), BUTTON_POSITIVE)
        assertEquals(0, store.all().size)
    }

    @Test fun manualSolarDataIsUsed() = prop { _, v ->
        v.findViewById<Chip>(R.id.prop_solar).performClick()
        idle()
        press(dialog(), BUTTON_NEGATIVE) // "Enter manually"
        val box = dialog().window!!.decorView
        val (sfi, k) = find<TextInputEditText>(box)
        sfi.setText("155")
        k.setText("4")
        press(dialog(), BUTTON_POSITIVE)
        val chip = v.findViewById<Chip>(R.id.prop_solar).text.toString()
        assertTrue(chip, "155" in chip && "4" in chip)
    }

    @Test fun shareSolarPutsASwxLineInTrafficCompose() = prop { s, v ->
        v.findViewById<Chip>(R.id.prop_solar).performClick()
        idle()
        press(dialog(), BUTTON_NEUTRAL)
        assertEquals(R.id.navigation_traffic, AppScreens.currentDestination(s))
        var input = ""
        s.onActivity { a -> input = a.findViewById<android.widget.EditText>(R.id.compose_input)?.text?.toString().orEmpty() }
        assertTrue(input, input.startsWith("#SWX") || "SWX" in input)
    }

    @Test fun modelDialogSwitchesToOursAndExplainsVoacapIsMissing() = prop { _, v ->
        v.findViewById<Chip>(R.id.prop_model).performClick()
        idle()
        choose(dialog(), 1)
        assertEquals(PropagationFragment.MODEL_OURS, prefs.getString(PropagationFragment.PREF_MODEL, null))
        assertEquals(v.context.getString(R.string.prop_model_ours), v.findViewById<Chip>(R.id.prop_model).text.toString())

        // The VOACAP engine is native code, not built for a test machine.
        v.findViewById<Chip>(R.id.prop_model).performClick()
        idle()
        choose(dialog(), 0)
        assertEquals(PropagationFragment.MODEL_OURS, prefs.getString(PropagationFragment.PREF_MODEL, null))
    }

    @Test fun noiseLevelCanBeChosen() = prop { _, v ->
        v.findViewById<Chip>(R.id.prop_model).performClick()
        idle()
        press(dialog(), BUTTON_NEUTRAL)
        choose(dialog(), 2)
        assertEquals(
            com.js8call.voacap.Voacap.Noise.entries[2],
            VoacapPath.noise(AppScreens.host(MainActivityHolder.of(v)).childFragmentManager.primaryNavigationFragment!!)
        )
    }

    private object MainActivityHolder {
        fun of(v: View) = generateSequence(v.context) { (it as? android.content.ContextWrapper)?.baseContext }
            .filterIsInstance<MainActivity>().first()
    }
}
