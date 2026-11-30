package com.js8call.example.ui

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.DialogInterface
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.MainActivity
import com.js8call.example.R
import com.js8call.example.service.JS8EngineService
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.idle
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast

/** Sync clock from GPS: permission, GPS off, waiting for fixes, the result, applying it, timing out. */
@RunWith(RobolectricTestRunner::class)
class GpsTimeSyncDialogTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val lm get() = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    @Before fun setUp() = AppScreens.resetSingletons()

    private fun open(s: ActivityScenario<MainActivity>): AlertDialog {
        var d: AlertDialog? = null
        s.onActivity { a -> GpsTimeSyncDialog.show(a.supportFragmentManager) }
        idle()
        s.onActivity { a ->
            d =
                (a.supportFragmentManager.findFragmentByTag(GpsTimeSyncDialog.TAG) as GpsTimeSyncDialog).dialog as AlertDialog
        }
        return d!!
    }

    private fun body(d: AlertDialog) = AppScreens.find<TextView>(d.window!!.decorView).map {
        it.text.toString()
    }.filter { it.length > 30 }.joinToString("\n")
    private fun fix(offsetMs: Long = 0, accuracy: Float = 5f) = Location(LocationManager.GPS_PROVIDER).apply {
        time = System.currentTimeMillis() + offsetMs
        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        this.accuracy = accuracy
        latitude = 36.0
        longitude = -86.0
    }

    @Test fun withoutPermissionItAsksFirst() = AppScreens.withApp { s ->
        val d = open(s)
        assertTrue(body(d), body(d).startsWith("Reading GPS time needs location permission"))
        AppScreens.press(d, DialogInterface.BUTTON_POSITIVE)
        assertTrue(d.isShowing)
    }

    @Test fun withLocationOffItSendsYouToTheSetting() = AppScreens.withApp { s ->
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        shadowOf(lm).setProviderEnabled(LocationManager.GPS_PROVIDER, false)
        val d = open(s)
        assertTrue(body(d), body(d).startsWith("Location is turned off"))
        AppScreens.press(d, DialogInterface.BUTTON_POSITIVE)
        s.onActivity { a -> assertEquals(Settings.ACTION_LOCATION_SOURCE_SETTINGS, shadowOf(a).nextStartedActivity.action) }
    }

    @Test fun threeFreshFixesGiveTheOffsetToApply() = AppScreens.withApp { s ->
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        shadowOf(lm).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        val d = open(s)
        assertTrue(body(d), body(d).startsWith("Waiting for GPS"))
        // A fix from before we asked doesn't count.
        shadowOf(lm).simulateLocation(fix().apply { elapsedRealtimeNanos = 0 })
        repeat(3) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            shadowOf(lm).simulateLocation(fix(offsetMs = 1_500))
            idle()
        }
        assertTrue(body(d), body(d).contains("1.50 s") || body(d).contains("1.49 s") || body(d).contains("1.51 s"))
        AppScreens.press(d, DialogInterface.BUTTON_POSITIVE)
        val started = generateSequence { shadowOf(app).nextStartedService }.toList()
        val drift = started.first { it.action == JS8EngineService.ACTION_SET_TIME_DRIFT }
        assertTrue(drift.getLongExtra(JS8EngineService.EXTRA_TIME_DRIFT_MS, 0L) in 1_400L..1_600L)
        assertTrue(ShadowToast.getTextOfLatestToast().startsWith("Time correction set from GPS"))
    }

    @Test fun aMockFixIsFlaggedAndTheMeasureCanBeRepeated() = AppScreens.withApp { s ->
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        shadowOf(lm).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        val d = open(s)
        repeat(3) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            shadowOf(lm).simulateLocation(fix(accuracy = 500f).apply { isMock = true })
            idle()
        }
        assertTrue(body(d), body(d).contains("matches GPS time"))
        assertTrue(body(d), body(d).contains("⚠"))
        AppScreens.press(d, DialogInterface.BUTTON_NEUTRAL) // measure again
        assertTrue(body(d), body(d).startsWith("Waiting for GPS"))
        AppScreens.press(d, DialogInterface.BUTTON_NEGATIVE)
        assertTrue(!d.isShowing)
    }

    @Test fun noFixInThreeMinutesOffersARetry() = AppScreens.withApp { s ->
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        shadowOf(lm).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        val d = open(s)
        repeat(185) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1)) }
        assertTrue(body(d), body(d).startsWith("No GPS fix yet"))
        AppScreens.press(d, DialogInterface.BUTTON_POSITIVE)
        assertTrue(body(d), body(d).startsWith("Waiting for GPS"))
    }
}
