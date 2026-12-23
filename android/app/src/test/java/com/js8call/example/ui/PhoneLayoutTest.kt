package com.js8call.example.ui

import android.app.Application
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.chip.Chip
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.snackbar.Snackbar
import com.js8call.example.MainActivity
import com.js8call.example.R
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.find
import com.js8call.example.testing.AppScreens.idle
import com.js8call.example.testing.ShadowMapLibre
import com.js8call.example.testing.ShadowMapView
import com.js8call.example.testing.ShadowOfflineManager
import com.js8call.example.ui.traffic.TrafficViewModel
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The screens on a phone held upright, 360 dp wide (Galaxy S23, less its system bars): nothing is
 * cut off, squeezed or on top of anything else, and Traffic leaves most of the screen to messages.
 * Text is measured with real fonts, or a squeezed title would still pass.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    qualifiers = "w360dp-h700dp-port-xxhdpi",
    instrumentedPackages = ["org.maplibre.android"],
    shadows = [ShadowMapLibre::class, ShadowMapView::class, ShadowOfflineManager::class]
)
class PhoneLayoutTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)
    private val density get() = app.resources.displayMetrics.density

    @Before fun setUp() {
        AppScreens.resetSingletons()
        prefs.edit().putString("callsign", "N0CALL").putString("grid", "FN31").commit()
    }

    private fun screen(dest: Int, block: (ActivityScenario<MainActivity>, View) -> Unit) = AppScreens.withApp { s ->
        TrafficViewModel.of(app).loadDemo()
        idle()
        block(s, AppScreens.open(s, dest).requireView())
    }

    /** Where [v] is on the screen, whether or not something clips it. */
    private fun place(v: View): Rect {
        val at = IntArray(2)
        v.getLocationInWindow(at)
        return Rect(at[0], at[1], at[0] + v.width, at[1] + v.height)
    }

    private fun assertWhole(what: String, v: View) {
        val seen = Rect()
        assertTrue("$what shows", v.isShown && v.getGlobalVisibleRect(seen))
        assertEquals("$what is not cut off", v.width, seen.width())
    }

    private fun <T : View> View.at(id: Int): T = findViewById(id)

    @Test fun theWaterfallIsAStripThatATapOpens() = screen(R.id.navigation_traffic) { s, v ->
        val waterfall: WaterfallView = v.at(R.id.traffic_waterfall)
        val box: View = v.at(R.id.traffic_waterfall_box)
        assertTrue(waterfall.compact)
        assertTrue("a strip: ${box.height / density} dp", box.height <= 40 * density)

        // A tap on the strip opens it and leaves the TX offset where it was.
        val offset = waterfall.txOffsetHz
        var moved: Float? = null
        waterfall.onOffsetChanged = { moved = it }
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            waterfall.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, action, waterfall.width / 4f, waterfall.height / 2f, 0))
        }
        idle()
        assertFalse(waterfall.compact)
        assertTrue(box.height >= 80 * density)
        assertNull(moved)
        assertEquals(offset, waterfall.txOffsetHz)

        // Open is remembered, and the arrow shrinks it again.
        AppScreens.open(s, R.id.navigation_nets)
        val again = AppScreens.open(s, R.id.navigation_traffic).requireView()
        assertFalse(again.at<WaterfallView>(R.id.traffic_waterfall).compact)
        again.at<View>(R.id.traffic_waterfall_fold).performClick()
        idle()
        assertTrue(again.at<WaterfallView>(R.id.traffic_waterfall).compact)
    }

    @Test fun theStationListFoldsBehindTheThreadTitle() = screen(R.id.navigation_traffic) { s, v ->
        val list: View = v.at(R.id.station_list)
        val forYou: View = v.at(R.id.thread_for_you)
        assertFalse(list.isShown)
        val messages = v.at<View>(R.id.thread_list).height
        assertTrue("messages get ${messages / density} dp", messages >= 330 * density)

        // An unread stored message shows on the title while its row is out of sight.
        assertFalse(forYou.isShown)
        TrafficViewModel.of(app).setInboxUnread(1)
        assertTrue(AppScreens.idleUntil { forYou.isShown })

        v.at<View>(R.id.thread_header).performClick()
        idle()
        assertTrue(list.isShown)
        assertFalse(forYou.isShown)

        AppScreens.open(s, R.id.navigation_nets)
        assertTrue("open is remembered", AppScreens.open(s, R.id.navigation_traffic).requireView().at<View>(R.id.station_list).isShown)
    }

    @Test fun theFrequencyIsReadableInFull() {
        for ((hz, shown) in listOf("14078000" to "20m · 14.078", "7107000" to "GhostNet 40m\n7.107")) {
            AppScreens.resetSingletons()
            prefs.edit().putString("last_frequency", hz).commit()
            screen(R.id.navigation_traffic) { _, v ->
                val freq: TextView = v.at(R.id.status_frequency)
                assertEquals(shown, freq.text.toString())
                assertWhole(shown, freq)
                val switch: MaterialSwitch = v.at(R.id.receiver_switch)
                assertTrue("still named for TalkBack", !switch.contentDescription.isNullOrBlank())
            }
        }
    }

    @Test fun aNoticeCoversNeitherTheMessageBoxNorTheTabs() = screen(R.id.navigation_traffic) { s, v ->
        v.notice(app.getString(R.string.band_pick_set_radio, "GhostNet 40m · 7.107"), Snackbar.LENGTH_INDEFINITE)
        var text: TextView? = null
        AppScreens.idleUntil(3_000) {
            s.onActivity { text = it.findViewById(com.google.android.material.R.id.snackbar_text) }
            (text?.height ?: 0) > 0
        }
        val shown = checkNotNull(text)
        assertEquals("nothing cut off the end", 0, shown.layout.getEllipsisCount(shown.lineCount - 1))
        assertTrue(place(shown).bottom <= place(v.at(R.id.tpl_row)).top)
    }

    /** Material holds a Snackbar that waits for another to leave only weakly, so memory is reclaimed here all along. */
    @Test fun aNoticeWaitingBehindAnotherIsNotLost() = screen(R.id.navigation_traffic) { s, v ->
        val done = AtomicBoolean()
        val collector = thread(isDaemon = true) {
            while (!done.get()) {
                System.gc()
                Thread.sleep(20)
            }
        }
        try {
            for (notice in listOf("first", "second", "third")) {
                v.notice(notice, Snackbar.LENGTH_INDEFINITE)
                var text = ""
                val shown = AppScreens.idleUntil(3_000) {
                    s.onActivity {
                        text =
                            it.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)?.text?.toString().orEmpty()
                    }
                    text == notice
                }
                assertTrue("waiting for '$notice', showing '$text'", shown)
            }
        } finally {
            done.set(true)
            collector.join()
        }
    }

    @Test fun netsTitleAndSwitchHaveRoom() = screen(R.id.navigation_nets) { _, v ->
        val title = find<TextView>(v).first { it.text.toString() == app.getString(R.string.nets_title) }
        assertEquals(1, title.lineCount)
        find<MaterialSwitch>(v).forEach { assertWhole("switch", it) }
        assertWhole("Add net", find<TextView>(v).first { it.text.toString() == app.getString(R.string.nets_add) })
    }

    @Test fun everyDigestTimeRangeShows() = screen(R.id.navigation_digest) { _, v ->
        val chips = find<Chip>(v)
        assertEquals(listOf("6 h", "24 h", "3 days", "7 days"), chips.map { it.text.toString() })
        chips.forEach { assertWhole(it.text.toString(), it) }
    }

    @Test fun mapButtonsStayClearOfTheFilters() = screen(R.id.navigation_map) { _, v ->
        AppScreens.idleUntil(300) { false }
        val filters: View = v.at(R.id.map_controls)
        val side: View = v.at(R.id.map_side)
        val legend: View = v.at(R.id.map_legend)
        find<Chip>(filters).forEach { assertWhole(it.text.toString(), it) }
        assertFalse("legend starts folded", legend.isShown)
        v.at<View>(R.id.map_legend_toggle).performClick()
        idle()
        assertTrue(legend.isShown)
        assertFalse(Rect.intersects(place(filters), place(side)))
        assertFalse(Rect.intersects(place(v.at(R.id.map_attribution)), place(side)))
    }

    @Test fun propagationLegendAndChartDoNotOverlap() = screen(R.id.navigation_propagation) { _, v ->
        AppScreens.idleUntil(300) { false }
        val legend: View = v.at(R.id.prop_legend)
        val toggle: View = v.at(R.id.prop_chart_toggle)
        assertTrue(legend.isShown)
        assertFalse(Rect.intersects(place(legend), place(toggle)))
        toggle.performClick()
        idle()
        assertFalse(legend.isShown)
        assertWhole("band chart", v.at(R.id.prop_chart))
    }

    @Config(qualifiers = "w780dp-h312dp-land-xxhdpi")
    @Test
    fun onItsSideThePhoneClosesTheListOnAPick() = screen(R.id.navigation_traffic) { _, v ->
        val list: androidx.recyclerview.widget.RecyclerView = v.at(R.id.station_list)
        assertFalse(list.isShown)
        v.at<View>(R.id.thread_header).performClick()
        AppScreens.idleUntil(3_000) { list.childCount > 1 }
        assertTrue(list.isShown)
        list.getChildAt(1).performClick()
        idle()
        assertFalse(list.isShown)
        assertFalse("not remembered for upright use", prefs.contains("traffic_list_open"))
    }

    @Config(qualifiers = "sw800dp-w1280dp-h800dp-land-xhdpi")
    @Test
    fun tabletsKeepTheFullWaterfallAndTheListBesideIt() = screen(R.id.navigation_traffic) { _, v ->
        assertFalse(v.at<WaterfallView>(R.id.traffic_waterfall).compact)
        assertFalse(v.at<View>(R.id.traffic_waterfall_fold).isShown)
        assertTrue(v.at<View>(R.id.station_list).isShown)
        assertFalse(v.at<View>(R.id.thread_header).hasOnClickListeners())
        assertEquals(app.getString(R.string.monitor_switch_label), v.at<MaterialSwitch>(R.id.receiver_switch).text.toString())
    }
}
