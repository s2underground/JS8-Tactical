package com.js8call.example.dashboard

import android.app.Application
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.testing.AppScreens
import com.js8call.example.ui.traffic.TrafficViewModel
import java.net.InetAddress
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The dashboard feed built from the Traffic model, and the settings helpers. */
@RunWith(RobolectricTestRunner::class)
class DashboardFeedTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val traffic get() = TrafficViewModel.of(app)

    @Before fun clean() = AppScreens.resetSingletons()

    @Test fun theFeedCarriesWhatWasHeard() {
        PreferenceManager.getDefaultSharedPreferences(app).edit()
            .putString("callsign", "Q1ABC").putString("grid", "FN31").commit()
        AppScreens.idleUntil(5_000) { traffic.historyLoaded.value == true }
        traffic.addFrame(1200, -10, 1000f, "Q2ABC: @GHOSTNET ROADS OPEN NORTH OF TOWN", 3, 0)
        traffic.addFrame(1200, -14, 1400f, "Q3XYZ: Q1ABC SNR -12", 3, 0)
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
        AppScreens.idle()

        val d = traffic.dashboardData()
        assertEquals("Q1ABC", d.baseCall)
        assertEquals("FN31", d.baseGrid)
        assertNotNull(d.baseLat)
        val bulletin = d.traffic.first { it.text.contains("ROADS OPEN") }
        assertEquals("Q2ABC", bulletin.from)
        assertEquals("@GHOSTNET", bulletin.to)
        assertFalse(bulletin.sent)
        assertTrue(bulletin.complete)
        assertEquals(-10, bulletin.snr)
        assertTrue(d.traffic.any { it.from == "Q3XYZ" && it.to == "Q1ABC" })
        assertTrue("newest first", d.traffic.zipWithNext().all { (a, b) -> a.timeMs >= b.timeMs })
        assertNotNull(d.digest)

        val j = JSONObject(d.toJson())
        assertEquals("Q1ABC", j.getJSONObject("base").getString("call"))
        assertTrue(j.getJSONArray("traffic").length() >= 2)
    }

    @Test fun settingsHelpers() {
        assertTrue(DashboardController.validPin("4821"))
        assertTrue(DashboardController.validPin("123456789012"))
        assertFalse(DashboardController.validPin("123"))
        assertFalse(DashboardController.validPin("1234567890123"))
        assertFalse(DashboardController.validPin("12a4"))
        assertTrue(DashboardController.validPort("8380"))
        assertFalse(DashboardController.validPort("80"))
        assertFalse(DashboardController.validPort("70000"))
        assertFalse(DashboardController.validPort("x"))
        assertEquals(DashboardController.DEFAULT_PORT, DashboardController.portFrom("nope"))
        assertEquals(9000, DashboardController.portFrom(" 9000 "))
        assertEquals(setOf("192.0.2.5:8380"), DashboardController.hostsFor(InetAddress.getByName("192.0.2.5"), 8380))
    }
}
