package com.js8call.example.ui.net

import android.app.Application
import android.content.DialogInterface
import android.content.Intent
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.js8call.example.MainActivity
import com.js8call.example.R
import com.js8call.example.team.TeamMember
import com.js8call.example.team.TeamRoster
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.idle
import com.js8call.example.testing.ShadowMapLibre
import com.js8call.example.testing.ShadowMapView
import com.js8call.example.testing.ShadowOfflineManager
import com.js8call.example.ui.TransmitViewModel
import com.js8call.example.ui.traffic.TrafficViewModel
import com.js8call.example.util.argBundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The net roster for a group: who checked in, who hasn't, and the optional net-control sends. */
@RunWith(RobolectricTestRunner::class)
@Config(
    instrumentedPackages = ["org.maplibre.android"],
    shadows = [ShadowMapLibre::class, ShadowMapView::class, ShadowOfflineManager::class]
)
class NetScreenTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)
    private val traffic get() = TrafficViewModel.of(app)
    private val queued get() = TransmitViewModel.of(app).queue.value.orEmpty().map { it.message.text }

    @Before fun clean() = AppScreens.resetSingletons()

    private fun net(block: (ActivityScenario<MainActivity>, View) -> Unit) {
        prefs.edit().putString("callsign", "N0CALL").putString("grid", "FN31").commit()
        AppScreens.withApp { s ->
            AppScreens.idleUntil(5_000) { traffic.historyLoaded.value == true }
            traffic.loadDemo()
            idle()
            block(s, AppScreens.open(s, R.id.navigation_net, argBundle(NetFragment.ARG_GROUP, "@team")).requireView())
        }
    }

    private fun texts(v: View) = AppScreens.texts(v)
    private fun tap(v: View, label: String, index: Int = 0) {
        AppScreens.find<MaterialButton>(v).filter { it.text == label }[index].performClick()
        idle()
    }
    private fun queueFromDialog(text: String? = null) {
        val d = AppScreens.dialog()
        text?.let { AppScreens.find<EditText>(d.window!!.decorView).single().setText(it) }
        AppScreens.press(d, DialogInterface.BUTTON_POSITIVE)
        AppScreens.idleUntil(3_000) { queued.isNotEmpty() }
    }

    @Test fun whoCheckedInOnTheGroup() = net { _, v ->
        assertTrue(texts(v).contains("Net @TEAM"))
        val t = texts(v)
        assertTrue(t.toString(), t.any { it.startsWith("CHECKED IN (") })
        assertTrue(t.any { it.startsWith("KN4XYZ") } && t.any { it.startsWith("W4QRP") })
    }

    @Test fun anExpectedListShowsWhoIsMissingAndCanPingThem() = net { _, v ->
        tap(v, "Expected…")
        AppScreens.find<EditText>(AppScreens.dialog().window!!.decorView).single().setText("kn4xyz w4qrp kx9zzz ac4lt")
        AppScreens.press(AppScreens.dialog(), DialogInterface.BUTTON_POSITIVE)
        val t = texts(v)
        assertTrue(t.toString(), t.any { it.startsWith("NOT CHECKED IN (") })
        assertTrue(t.contains("Not heard"))
        assertTrue("AC4LT was on the air, not on the group", t.any { it.startsWith("On the air, last heard") })
        tap(v, "Ping (SNR?)")
        queueFromDialog()
        assertTrue(queued.toString(), queued.any { "SNR?" in it })
    }

    @Test fun rollCallAckAndCallingTheNetAreShownFirst() = net { _, v ->
        prefs.edit().putString("net_expected_@TEAM", "KX9ZZZ").commit()
        AppScreens.find<Chip>(v).first { it.text == "1 h" }.performClick()
        idle()
        tap(v, "Roll call missing")
        queueFromDialog()
        tap(v, "ACK")
        queueFromDialog("ACK TNX")
        tap(v, "Call the net")
        queueFromDialog()
        AppScreens.idleUntil(3_000) { queued.size >= 3 }
        assertTrue(queued.toString(), queued.any { "KX9ZZZ" in it } && queued.any { "ACK TNX" in it } && queued.any { "NET OPEN" in it })
    }

    @Test fun anEmptyEditSendsNothing() = net { _, v ->
        tap(v, "Call the net")
        val d = AppScreens.dialog()
        AppScreens.find<EditText>(d.window!!.decorView).single().setText("  ")
        AppScreens.press(d, DialogInterface.BUTTON_POSITIVE)
        Thread.sleep(200)
        idle()
        assertTrue(queued.isEmpty())
    }

    @Test fun theTeamRosterCanBeTheExpectedList() = net { _, v ->
        prefs.edit().putString(TeamRoster.KEY, TeamRoster.encode(listOf(TeamMember("KX9ZZZ"), TeamMember("KN4XYZ")))).commit()
        tap(v, "Expected…")
        AppScreens.press(AppScreens.dialog(), DialogInterface.BUTTON_NEUTRAL)
        assertEquals("KX9ZZZ KN4XYZ", prefs.getString("net_expected_@TEAM", null))
        assertTrue(texts(v).any { it.startsWith("NOT CHECKED IN (1)") })
    }

    @Test fun startNowEmptiesTheWindow() = net { _, v ->
        AppScreens.find<Chip>(v).first { it.text == "Start now" }.performClick()
        idle()
        assertTrue(texts(v).contains(app.getString(R.string.net_none_yet)))
    }

    @Test fun openingAStationGoesToItsTraffic() = net { s, v ->
        tap(v, "Open")
        assertEquals(R.id.navigation_traffic, AppScreens.currentDestination(s))
        assertTrue(traffic.selected.value != TrafficViewModel.ALL)
    }

    @Test fun theLogCanBeShared() = net { s, v ->
        AppScreens.find<TextView>(v).first { it.text == "Share log" }.performClick()
        idle()
        s.onActivity { a ->
            val i = shadowOf(a).nextStartedActivity
            assertEquals(Intent.ACTION_CHOOSER, i.action)
        }
    }
}
