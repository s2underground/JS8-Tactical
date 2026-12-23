package com.js8call.example.ui

import android.app.Application
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.button.MaterialButton
import com.js8call.example.R
import com.js8call.example.reports.ReportDrafts
import com.js8call.example.reports.ReportStore
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.idle
import com.js8call.example.testing.ShadowMapLibre
import com.js8call.example.testing.ShadowMapView
import com.js8call.example.testing.ShadowOfflineManager
import com.js8call.example.ui.reports.ReportEditorFragment
import com.js8call.example.ui.reports.ReportsFragment
import com.js8call.example.ui.traffic.TrafficViewModel
import com.js8call.example.util.argBundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The app on a tablet in landscape (the field set-up: Tab Active5): every screen opens in its
 * wide layout, and Reports works as list on the left, the open report on the right.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    qualifiers = "sw800dp-w1280dp-h800dp-land-xhdpi",
    instrumentedPackages = ["org.maplibre.android"],
    shadows = [ShadowMapLibre::class, ShadowMapView::class, ShadowOfflineManager::class]
)
class TabletLayoutTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val store get() = ReportStore.of(app)

    @Before fun setUp() {
        AppScreens.resetSingletons()
        PreferenceManager.getDefaultSharedPreferences(app).edit().putString("callsign", "N0CALL").putString("grid", "FN31").commit()
    }

    @Test fun everyScreenOpensInItsWideLayout() = AppScreens.withApp { s ->
        AppScreens.idleUntil(5_000) { TrafficViewModel.of(app).historyLoaded.value == true }
        TrafficViewModel.of(app).loadDemo()
        idle()
        for (dest in listOf(
            R.id.navigation_traffic, R.id.navigation_monitor, R.id.navigation_messages, R.id.navigation_everything,
            R.id.navigation_nets, R.id.navigation_propagation, R.id.navigation_team, R.id.navigation_digest,
            R.id.navigation_library, R.id.navigation_guide, R.id.navigation_settings
        )) {
            val f = AppScreens.open(s, dest)
            assertTrue("$dest", f.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        }
        val c = AppScreens.open(s, R.id.navigation_conversation, argBundle("callsign", "KN4XYZ"))
        assertTrue(c.isAdded)
    }

    private fun reports(s: androidx.test.core.app.ActivityScenario<com.js8call.example.MainActivity>) =
        AppScreens.open(s, R.id.navigation_reports) as ReportsFragment

    private fun detail(f: ReportsFragment) = f.childFragmentManager.findFragmentById(R.id.reports_detail)

    @Test fun reportsListOnTheLeftAndTheOpenReportOnTheRight() = AppScreens.withApp { s ->
        val now = System.currentTimeMillis()
        store.put(
            ReportDrafts.Draft(
                id = "armed",
                kind = "SITREP",
                to = "@TEAM",
                values = mapOf("S" to "GREEN"),
                schedule = ReportDrafts.Schedule(now - 60_000L, repeatMin = 60),
                createdMs = now,
                updatedMs = now
            )
        )
        store.put(
            ReportDrafts.Draft(
                id = "missed",
                title = "Old check-in",
                body = "all well",
                createdMs = now - 3 * 86_400_000L,
                updatedMs = now - 3 * 86_400_000L,
                lastResult = "missed",
                lastSentMs = now - 86_400_000L
            )
        )
        var f = reports(s)
        idle()
        val v = f.requireView()
        assertTrue("nothing open yet", detail(f) is ReportsFragment.EmptyDetail)
        val texts = AppScreens.texts(v)
        assertTrue(texts.toString(), texts.contains("ARMED") && texts.contains("Old check-in"))

        // Search narrows the list.
        val search = AppScreens.find<EditText>(v).first { it.hint == app.getString(R.string.reports_search) }
        search.setText("check-in")
        idle()
        assertFalse(AppScreens.texts(v).contains("ARMED"))
        search.setText("")
        idle()

        // A row opens in the right-hand pane; the same row again changes nothing.
        AppScreens.find<TextView>(v).first { it.text == "Old check-in" }.let { (it.parent.parent as View).performClick() }
        idle()
        assertTrue(detail(f) is ReportEditorFragment)
        val first = detail(f)
        AppScreens.find<TextView>(v).first { it.text == "Old check-in" }.let { (it.parent.parent as View).performClick() }
        idle()
        assertTrue(first === detail(f))

        // New report: opens on the right; switching away from it, still blank, discards it.
        AppScreens.find<MaterialButton>(v).first { it.text == app.getString(R.string.reports_new) }.performClick()
        idle()
        val blankId = (detail(f) as ReportEditorFragment).requireArguments().getString(ReportEditorFragment.ARG_ID)!!
        assertTrue(store.get(blankId) != null)
        AppScreens.find<TextView>(f.requireView()).first { it.text == "Old check-in" }.let { (it.parent.parent as View).performClick() }
        idle()
        assertNull("blank report discarded", store.get(blankId))

        // The open one deleted: the pane empties.
        f.onDeleted("missed")
        idle()
        assertTrue(detail(f) is ReportsFragment.EmptyDetail)

        // Reopening the tab remembers the last report opened.
        f.open("armed")
        idle()
        AppScreens.open(s, R.id.navigation_traffic)
        f = reports(s)
        idle()
        assertEquals("armed", (detail(f) as? ReportEditorFragment)?.requireArguments()?.getString(ReportEditorFragment.ARG_ID))
    }
}
