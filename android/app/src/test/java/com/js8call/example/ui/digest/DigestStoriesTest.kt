package com.js8call.example.ui.digest

import android.app.Application
import android.view.View
import android.widget.TextView
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.button.MaterialButton
import com.js8call.example.MainActivity
import com.js8call.example.R
import com.js8call.example.ai.AiModels
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.find
import com.js8call.example.testing.AppScreens.idle
import com.js8call.example.testing.ShadowMapLibre
import com.js8call.example.testing.ShadowMapView
import com.js8call.example.testing.ShadowOfflineManager
import com.js8call.example.ui.traffic.TrafficViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The news roll-up on the Digest with AI on: bulletins grouped into stories, sources counted by the app. */
@RunWith(RobolectricTestRunner::class)
@Config(
    instrumentedPackages = ["org.maplibre.android"],
    shadows = [ShadowMapLibre::class, ShadowMapView::class, ShadowOfflineManager::class]
)
class DigestStoriesTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val traffic get() = TrafficViewModel.of(app)

    @Before fun clean() = AppScreens.resetSingletons()

    private val flood = "@ALLCALL BRIDGE ON ROUTE NINE WASHED OUT BY FLOODING NEAR MILLTOWN, AVOID THE AREA AND USE COUNTY ROADS"
    private val flood2 = "@ALLCALL FLOODING HAS WASHED OUT THE ROUTE NINE BRIDGE AT MILLTOWN, COUNTY ROADS STILL OPEN TO TRAFFIC"
    private val shelter = "@ALLCALL SHELTER OPEN AT LINCOLN SCHOOL GYM WITH WATER FOOD AND COTS FOR FAMILIES UNTIL FURTHER NOTICE"

    private fun digest(block: (ActivityScenario<MainActivity>, View) -> Unit) {
        PreferenceManager.getDefaultSharedPreferences(app).edit()
            .putBoolean(AiModels.PREF_ENABLED, true).putString("callsign", "N0CALL").putString("grid", "FN31").commit()
        AppScreens.withApp { s ->
            // Frames that arrive while the saved history loads wait for it; let it finish first.
            AppScreens.idleUntil(5_000) { traffic.historyLoaded.value == true }
            traffic.addFrame(1200, -10, 1000f, "KN4XYZ: $flood", 3, 0)
            traffic.addFrame(1200, -12, 1300f, "N0DEF: $flood", 3, 0) // passed on word for word
            traffic.addFrame(1200, -8, 1600f, "W4QRP: $flood2", 3, 0) // the same story in other words
            traffic.addFrame(1200, -9, 1900f, "AC4LT: $shelter", 3, 0)
            traffic.addFrame(1200, -9, 2200f, "KF4MNO: @ALLCALL POWER IS OUT ACROSS THE EAST SIDE OF TOWN SINCE THIS MORNING,", 1, 0)
            // The picture is rebuilt shortly after a burst of frames.
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
            idle()
            block(s, AppScreens.open(s, R.id.navigation_digest).requireView())
        }
    }

    private fun texts(v: View) = AppScreens.texts(v)

    @Test fun bulletinsBecomeStoriesWithTheirSourcesCounted() = digest { _, v ->
        val t = texts(v)
        assertTrue(t.toString(), t.any { it.startsWith("STORIES (") })
        assertTrue(
            "two stations told the flood story in their own words: ${t.filter { "source" in it }}",
            t.any { "2 independent sources" in it && "relayed by N0DEF" in it }
        )
        assertTrue(t.any { "1 source: AC4LT" in it })
        assertTrue(
            "no model here: the card says how to get one",
            t.any { it == v.context.getString(R.string.ai_overview_no_model) } ||
                t.any { it == v.context.getString(R.string.ai_overview_off) } ||
                t.any { it == v.context.getString(R.string.ai_overview_no_engine) }
        )
    }

    @Test fun aStoryOpensItsSourcesAndEachLeadsToTraffic() = digest { s, v ->
        val row = find<TextView>(v).first { "2 independent sources" in it.text }.parent as View
        row.performClick()
        idle()
        val d = AppScreens.dialog()
        val body = AppScreens.texts(d.window!!.decorView)
        assertTrue(body.toString(), body.any { "relayed copy" in it } && body.any { "own report" in it })
        assertTrue(body.any { it.startsWith("KN4XYZ → everyone") || it.startsWith("KN4XYZ → @ALLCALL") })
        find<MaterialButton>(d.window!!.decorView).first { it.text.startsWith("Open W4QRP") }.performClick()
        idle()
        assertEquals(R.id.navigation_traffic, AppScreens.currentDestination(s))
        assertEquals("W4QRP", traffic.selected.value)
    }
}
