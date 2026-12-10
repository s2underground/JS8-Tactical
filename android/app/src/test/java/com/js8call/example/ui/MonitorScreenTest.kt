package com.js8call.example.ui

import android.Manifest
import android.app.Application
import android.content.DialogInterface.BUTTON_NEUTRAL
import android.content.DialogInterface.BUTTON_POSITIVE
import android.content.Intent
import android.view.View
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.js8call.example.MainActivity
import com.js8call.example.R
import com.js8call.example.service.JS8EngineService
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.choose
import com.js8call.example.testing.AppScreens.dialog
import com.js8call.example.testing.AppScreens.idle
import com.js8call.example.testing.AppScreens.press
import com.js8call.example.testing.ShadowMapLibre
import com.js8call.example.testing.ShadowMapView
import com.js8call.example.testing.ShadowOfflineManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPopupMenu

/** The Monitor (radio) screen: what each control asks the engine service to do. */
@RunWith(RobolectricTestRunner::class)
@Config(
    instrumentedPackages = ["org.maplibre.android"],
    shadows = [ShadowMapLibre::class, ShadowMapView::class, ShadowOfflineManager::class]
)
class MonitorScreenTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @Before fun clean() = AppScreens.resetSingletons()

    private fun monitor(micAllowed: Boolean = true, block: (ActivityScenario<MainActivity>, View) -> Unit) {
        if (micAllowed) {
            shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        } else {
            shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        }
        AppScreens.withApp { s ->
            val v = AppScreens.open(s, R.id.navigation_monitor).requireView()
            drainServices()
            block(s, v)
        }
    }

    private fun drainServices() {
        @Suppress("ControlFlowWithEmptyBody")
        while (shadowOf(app).nextStartedService != null) {
            // Each call takes one queued service start off the list.
        }
    }

    /** The next request to the engine service with [action], skipping any others. */
    private fun serviceCall(action: String): Intent? {
        while (true) {
            val i = shadowOf(app).nextStartedService ?: return null
            if (i.action == action) return i
        }
    }

    @Test fun receiverSwitchStartsAndStopsTheEngine() = monitor { _, v ->
        val power = v.findViewById<MaterialSwitch>(R.id.power_switch)
        power.isChecked = true
        idle()
        assertNotNull("engine started", serviceCall(JS8EngineService.ACTION_START))
        power.isChecked = false
        idle()
        assertNotNull("engine stopped", serviceCall(JS8EngineService.ACTION_STOP))
    }

    @Test fun withoutTheMicrophoneTheEngineIsNotStarted() = monitor(micAllowed = false) { _, v ->
        v.findViewById<MaterialSwitch>(R.id.power_switch).isChecked = true
        idle()
        assertNull(serviceCall(JS8EngineService.ACTION_START))
    }

    @Test fun pickingAFrequencyTunesTheRadioAndIsRemembered() = monitor { _, v ->
        val button = v.findViewById<MaterialButton>(R.id.frequency_button)
        val before = button.text.toString()
        button.performClick()
        idle()
        val d = dialog()
        val pick = if (d.listView.checkedItemPosition == 1) 2 else 1
        choose(d, pick)
        val call = serviceCall(JS8EngineService.ACTION_SET_FREQUENCY)
        assertNotNull(call)
        val hz = call!!.getLongExtra(JS8EngineService.EXTRA_FREQUENCY_HZ, -1)
        assertTrue("$hz Hz", hz > 1_000_000)
        assertEquals(hz.toString(), PreferenceManager.getDefaultSharedPreferences(app).getString("last_frequency", null))
        assertTrue(button.text.toString() != before)
    }

    private fun driftDialog(v: View): Pair<TextInputEditText, androidx.appcompat.app.AlertDialog> {
        v.findViewById<View>(R.id.drift_text).performClick()
        idle()
        val d = dialog()
        return d.findViewById<TextInputEditText>(R.id.drift_input)!! to d
    }

    @Test fun timeDriftNudgesAndSets() = monitor { _, v ->
        val (input, d) = driftDialog(v)
        input.setText("0")
        for ((id, ms) in listOf(
            R.id.nudge_plus_second to 1000L,
            R.id.nudge_plus_fine to 100L,
            R.id.nudge_minus_fine to -100L,
            R.id.nudge_minus_second to -1000L,
            R.id.nudge_plus_fine to 100L
        )) {
            val now = input.text.toString().toLong()
            d.findViewById<MaterialButton>(id)!!.performClick()
            assertEquals(now + ms, input.text.toString().toLong())
        }
        press(d, BUTTON_POSITIVE)
        assertEquals(100L, serviceCall(JS8EngineService.ACTION_SET_TIME_DRIFT)?.getLongExtra(JS8EngineService.EXTRA_TIME_DRIFT_MS, -1))
    }

    @Test fun timeDriftOutOfRangeIsRefused() = monitor { _, v ->
        val (input, d) = driftDialog(v)
        input.setText("45000")
        press(d, BUTTON_POSITIVE)
        assertTrue("dialog stays open", d.isShowing)
        assertNotNull(d.findViewById<TextInputLayout>(R.id.drift_input_layout)!!.error)
        assertNull(serviceCall(JS8EngineService.ACTION_SET_TIME_DRIFT))
        press(d, BUTTON_NEUTRAL)
        assertEquals("0", input.text.toString())
    }

    private fun overflow(v: View, item: Int) {
        v.findViewById<View>(R.id.monitor_overflow).performClick()
        val popup = ShadowPopupMenu.getLatestPopupMenu()
        shadowOf(popup).onMenuItemClickListener.onMenuItemClick(popup.menu.findItem(item))
        idle()
    }

    @Test fun overflowMenu() = monitor { _, v ->
        overflow(v, R.id.action_time_sync)
        assertNotNull(serviceCall(JS8EngineService.ACTION_TIME_SYNC_ONCE))
        overflow(v, R.id.action_time_drift_reset)
        assertEquals(0L, serviceCall(JS8EngineService.ACTION_SET_TIME_DRIFT)?.getLongExtra(JS8EngineService.EXTRA_TIME_DRIFT_MS, -1))
        overflow(v, R.id.action_audio_device)
        overflow(v, R.id.action_time_drift_adjust)
        assertTrue(dialog().isShowing)
        overflow(v, R.id.action_time_sync_gps)
    }
}
