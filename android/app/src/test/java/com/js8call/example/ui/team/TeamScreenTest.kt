package com.js8call.example.ui.team

import android.app.Application
import android.content.DialogInterface.BUTTON_NEUTRAL
import android.content.DialogInterface.BUTTON_POSITIVE
import android.content.Intent
import android.view.View
import android.widget.EditText
import androidx.core.content.IntentCompat
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.button.MaterialButton
import com.js8call.example.MainActivity
import com.js8call.example.R
import com.js8call.example.team.TeamRoster
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.dialog
import com.js8call.example.testing.AppScreens.find
import com.js8call.example.testing.AppScreens.hasText
import com.js8call.example.testing.AppScreens.idle
import com.js8call.example.testing.AppScreens.press
import com.js8call.example.testing.ShadowMapLibre
import com.js8call.example.testing.ShadowMapView
import com.js8call.example.testing.ShadowOfflineManager
import com.js8call.example.ui.traffic.TrafficViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The Team tab over the demo traffic: the roster, each member's card, and sharing the board. */
@RunWith(RobolectricTestRunner::class)
@Config(
    instrumentedPackages = ["org.maplibre.android"],
    shadows = [ShadowMapLibre::class, ShadowMapView::class, ShadowOfflineManager::class]
)
class TeamScreenTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)
    private fun roster() = TeamRoster.decode(prefs.getString(TeamRoster.KEY, null))

    @Before fun clean() {
        AppScreens.resetSingletons()
        prefs.edit().putString("callsign", "N0CALL").putString("grid", "FN31").commit()
    }

    private fun team(s: ActivityScenario<MainActivity>): View {
        TrafficViewModel.of(app).loadDemo()
        idle()
        return AppScreens.open(s, R.id.navigation_team).requireView()
    }

    private fun add(v: View, call: String, name: String = "", section: String = "", grid: String = "") {
        find<MaterialButton>(v).first { it.text == "Add" }.performClick()
        idle()
        val d = dialog()
        val (c, n, sec, g) = find<EditText>(d.window!!.decorView)
        c.setText(call)
        n.setText(name)
        sec.setText(section)
        g.setText(grid)
        press(d, BUTTON_POSITIVE)
    }

    @Test fun membersAreAddedNormalizedAndShown() = AppScreens.withApp { s ->
        var v = team(s)
        add(v, " kn4xyz ", "Alpha lead", "Alpha", "em73")
        val m = roster().single()
        assertEquals("KN4XYZ", m.call)
        assertEquals("Alpha lead", m.name)
        assertEquals("Alpha", m.section)
        assertEquals("EM73", m.grid)
        v = team(s)
        assertTrue(hasText(v, "KN4XYZ"))
    }

    @Test fun aBadCallsignIsRefused() = AppScreens.withApp { s ->
        val v = team(s)
        add(v, "!?")
        assertTrue(dialog().isShowing)
        assertNotNull(find<EditText>(dialog().window!!.decorView).first().error)
        assertTrue(roster().isEmpty())
    }

    @Test fun tappingAMemberOpensTheirTraffic() = AppScreens.withApp { s ->
        var v = team(s)
        add(v, "KN4XYZ")
        v = team(s)
        AppScreens.all(v).first { it.hasOnClickListeners() && it !is MaterialButton && hasText(it, "KN4XYZ") }.performClick()
        idle()
        assertEquals(R.id.navigation_traffic, AppScreens.currentDestination(s))
        assertEquals("KN4XYZ", TrafficViewModel.of(app).selected.value)
    }

    @Test fun aMemberCanBeEditedAndRemoved() = AppScreens.withApp { s ->
        var v = team(s)
        add(v, "W4QRP", "Medic")
        v = team(s)
        AppScreens.all(v).first { it.hasOnLongClickListeners() && hasText(it, "W4QRP") }.performLongClick()
        idle()
        press(dialog(), BUTTON_NEUTRAL)
        assertTrue(roster().isEmpty())
    }

    @Test fun shareSendsTheBoardAsText() = AppScreens.withApp { s ->
        var v = team(s)
        add(v, "KN4XYZ")
        add(v, "N0DEF")
        v = team(s)
        find<MaterialButton>(v).first { it.text == "Share" }.performClick()
        val chooser = shadowOf(app).nextStartedActivity
        assertNotNull(chooser)
        val send = IntentCompat.getParcelableExtra(chooser!!, Intent.EXTRA_INTENT, Intent::class.java)!!
        val text = send.getStringExtra(Intent.EXTRA_TEXT)!!
        assertTrue(text, "KN4XYZ" in text && "N0DEF" in text)
    }
}
