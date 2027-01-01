package com.js8call.example.ui

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.DialogInterface
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.MainActivity
import com.js8call.example.R
import com.js8call.example.atak.AtakBridge
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.idle
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast

/** Settings actions: the grid from GPS, rig type hints, ATAK test and removal, history clearing. */
@RunWith(RobolectricTestRunner::class)
class SettingsActionsTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)
    private val lm get() = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    @Before fun setUp() {
        AppScreens.resetSingletons()
        prefs.edit().putString("callsign", "N0CALL").putString("grid", "FN31").commit()
    }

    private fun settings(s: ActivityScenario<MainActivity>) = AppScreens.open(s, R.id.navigation_settings) as PreferenceFragmentCompat
    private fun grid(f: PreferenceFragmentCompat) = f.findPreference<GridSquarePreference>("grid")!!
    private fun useGps(f: PreferenceFragmentCompat) {
        grid(f).onUpdateClickListener?.invoke()
        idle()
    }
    private fun fix(lat: Double, lon: Double, ageMs: Long = 0) = Location(LocationManager.GPS_PROVIDER).apply {
        latitude = lat
        longitude = lon
        time = System.currentTimeMillis() - ageMs
    }

    @Test fun aRecentFixSetsTheGrid() = AppScreens.withApp { s ->
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        shadowOf(lm).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        shadowOf(lm).simulateLocation(fix(36.1627, -86.7816))
        useGps(settings(s))
        assertTrue(prefs.getString("grid", null)!!, prefs.getString("grid", null)!!.startsWith("EM66OD"))
    }

    @Test fun withoutARecentFixItWaitsForOne() = AppScreens.withApp { s ->
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        shadowOf(lm).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        shadowOf(lm).simulateLocation(fix(0.0, 0.0, ageMs = 60 * 60_000L)) // an hour old: not used
        useGps(settings(s))
        assertEquals("FN31", prefs.getString("grid", null))
        shadowOf(lm).simulateLocation(fix(40.7128, -74.0060))
        idle()
        assertTrue(prefs.getString("grid", null)!!, prefs.getString("grid", null)!!.startsWith("FN20"))
    }

    @Test fun noFixInTimeLeavesTheGridAlone() = AppScreens.withApp { s ->
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        shadowOf(lm).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        useGps(settings(s))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(21))
        shadowOf(lm).simulateLocation(fix(40.7128, -74.0060))
        idle()
        assertEquals("the late fix is ignored", "FN31", prefs.getString("grid", null))
    }

    @Test fun noLocationProviderSaysSo() = AppScreens.withApp { s ->
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        shadowOf(lm).setProviderEnabled(LocationManager.GPS_PROVIDER, false)
        shadowOf(lm).setProviderEnabled(LocationManager.NETWORK_PROVIDER, false)
        useGps(settings(s))
        assertEquals("FN31", prefs.getString("grid", null))
    }

    @Test fun pickingAnSdrOrUvProRigGivesAHint() = AppScreens.withApp { s ->
        val f = settings(s)
        val type = f.findPreference<ListPreference>("rig_type")!!
        for (v in listOf("btech_uvpro", "rtl_sdr", "airspy_hf", "hamlib_usb")) assertTrue(type.callChangeListener(v))
        idle()
        assertTrue(f.findPreference<Preference>("rig_control_enabled")!!.callChangeListener(true))
        idle()
    }

    @Test fun atakTargetShowsHostAndPortOnlyForCustom() = AppScreens.withApp { s ->
        val f = settings(s)
        val target = f.findPreference<ListPreference>(AtakBridge.KEY_TARGET)!!
        target.callChangeListener("custom")
        assertTrue(f.findPreference<Preference>(AtakBridge.KEY_HOST)!!.isVisible)
        target.callChangeListener("local")
        assertFalse(f.findPreference<Preference>(AtakBridge.KEY_HOST)!!.isVisible)
        f.findPreference<Preference>("atak_help")!!.performClick()
        idle()
        assertTrue(AppScreens.dialog().isShowing)
    }

    @Test fun atakTestPointAndRemoveAll() {
        val atak = DatagramSocket(0, InetAddress.getLoopbackAddress()).apply { soTimeout = 3_000 }
        atak.use {
            prefs.edit().putBoolean(AtakBridge.KEY_ENABLED, true).putString(AtakBridge.KEY_TARGET, "custom")
                .putString(AtakBridge.KEY_HOST, "127.0.0.1").putString(AtakBridge.KEY_PORT, atak.localPort.toString()).commit()
            AppScreens.withApp { s ->
                val f = settings(s)
                f.findPreference<Preference>("atak_test")!!.performClick()
                val buf = ByteArray(8192)
                atak.receive(DatagramPacket(buf, buf.size))
                AppScreens.idleUntil(3_000) { f.findPreference<Preference>("atak_test")!!.summary?.contains("point updates sent") == true }
                assertTrue(
                    "${f.findPreference<Preference>("atak_test")!!.summary}",
                    f.findPreference<Preference>("atak_test")!!.summary!!.contains("sent")
                )

                f.findPreference<Preference>("atak_remove")!!.performClick()
                idle()
                AppScreens.press(AppScreens.dialog(), DialogInterface.BUTTON_POSITIVE)
                atak.receive(DatagramPacket(buf, buf.size))
                assertTrue(String(buf).contains("t-x-d-d"))
            }
        }
    }

    @Test fun theAtakTestNeedsAGrid() = AppScreens.withApp { s ->
        prefs.edit().putString("grid", "").commit()
        val before = AtakBridge.status
        val test = settings(s).findPreference<Preference>("atak_test")!!
        test.performClick()
        idle()
        assertEquals("nothing sent without a grid", before, AtakBridge.status)
    }

    @Test fun historyKeepAndClear() = AppScreens.withApp { s ->
        val f = settings(s)
        val keep = f.findPreference<ListPreference>(com.js8call.example.ui.traffic.TrafficHistory.KEY_KEEP_HOURS)!!
        assertTrue(keep.callChangeListener("24"))
        idle()
        f.findPreference<Preference>("history_clear")!!.performClick()
        idle()
        AppScreens.press(AppScreens.dialog(), DialogInterface.BUTTON_POSITIVE)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
        assertEquals("Nothing saved on this device", f.findPreference<Preference>("history_clear")!!.summary)
    }

    @Test fun theMessageLogSwitchIsAllowed() = AppScreens.withApp { s ->
        assertTrue(settings(s).findPreference<Preference>("log_messages_to_file")!!.callChangeListener(true))
        ShadowToast.reset()
    }

    @Test fun theNotificationsRowSaysWhetherTheyAreOnAndOpensThePhonesSettings() = AppScreens.withApp { s ->
        val nm = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        nm.setNotificationsEnabled(false)
        val f = settings(s)
        val row = f.findPreference<Preference>("notification_settings")!!
        assertEquals(app.getString(R.string.settings_notifications_off), row.summary)
        nm.setNotificationsEnabled(true)
        s.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        s.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        assertEquals(app.getString(R.string.settings_notifications_on), row.summary)
        row.performClick()
        s.onActivity { a ->
            val open = shadowOf(a).nextStartedActivity
            assertEquals(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS, open.action)
            assertEquals(app.packageName, open.getStringExtra(android.provider.Settings.EXTRA_APP_PACKAGE))
        }
    }
}
