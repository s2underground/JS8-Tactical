package com.js8call.example.ui.traffic

import android.app.Application
import android.view.View
import android.widget.EditText
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.chip.Chip
import com.js8call.example.MainActivity
import com.js8call.example.R
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.find
import com.js8call.example.testing.AppScreens.hasText
import com.js8call.example.testing.AppScreens.idle
import com.js8call.example.testing.ShadowMapLibre
import com.js8call.example.testing.ShadowMapView
import com.js8call.example.testing.ShadowOfflineManager
import com.js8call.example.ui.TransmitViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPopupMenu

/**
 * The Traffic screen over the app's demo traffic. No engine runs in a test, so whatever the
 * operator sends stays in the send queue, where the test reads exactly what would go on the air.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    instrumentedPackages = ["org.maplibre.android"],
    shadows = [ShadowMapLibre::class, ShadowMapView::class, ShadowOfflineManager::class]
)
class TrafficScreenTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)
    private val traffic get() = TrafficViewModel.of(app)
    private val queued get() = TransmitViewModel.of(app).queue.value.orEmpty().map { it.message.text }

    @Before fun clean() = AppScreens.resetSingletons()

    private companion object {
        // TrafficFragment's own (private) setting keys.
        const val KEY_AUTOREPLY = "autoreply_enabled"
        const val KEY_SCREEN_ON = "keep_screen_on"
    }

    private fun screen(callsign: String? = "N0CALL", block: (ActivityScenario<MainActivity>, View) -> Unit) {
        prefs.edit().putString("callsign", callsign.orEmpty()).putString("grid", "FN31").commit()
        AppScreens.withApp { s ->
            traffic.loadDemo()
            idle()
            block(s, AppScreens.open(s, R.id.navigation_traffic).requireView())
        }
    }

    /**
     * The row for [call], bound by the list's own adapter. RecyclerView only lays out the rows that
     * fit on a test's screen, so the row is built here exactly as the list would build it.
     */
    private fun stationRow(v: View, call: String): View {
        val list = v.findViewById<RecyclerView>(R.id.station_list)
        val adapter = list.adapter as StationAdapter
        // The list works out its changes on a background thread: wait until it shows the latest rows.
        AppScreens.idleUntil(3_000) { adapter.currentList == traffic.stations.value }
        val i = adapter.currentList.indexOfFirst { it.key == call }
        check(i >= 0) { "no row for $call in ${adapter.currentList.map { it.key }}" }
        val holder = adapter.createViewHolder(list, adapter.getItemViewType(i))
        adapter.bindViewHolder(holder, i)
        return holder.itemView
    }

    private fun type(v: View, text: String) {
        v.findViewById<EditText>(R.id.compose_input).setText(text)
        v.findViewById<View>(R.id.send_button).performClick()
        AppScreens.idleUntil(3_000) { false } // let the queue's save-then-queue finish
    }

    @Test fun listsTheDemoStations() = screen { _, v ->
        for (call in listOf("KN4XYZ", "W4QRP", "N0DEF")) {
            val row = stationRow(v, call)
            assertTrue(call, hasText(row, call))
            assertTrue("$call shows its SNR", AppScreens.texts(row).any { "dB" in it })
        }
    }

    @Test fun tappingAStationOpensItsThreadAndTappingAgainShowsEveryone() = screen { _, v ->
        stationRow(v, "KN4XYZ").performClick()
        idle()
        assertEquals("KN4XYZ", traffic.selected.value)
        assertTrue(hasText(v.findViewById(R.id.thread_title), "KN4XYZ"))
        val thread = traffic.thread.value.orEmpty().filterIsInstance<TrafficViewModel.ThreadItem.Incoming>()
        assertTrue("its messages show: ${thread.map { it.message.bodyText }}", thread.any { "ROAD BLOCKED" in it.message.bodyText })
        assertTrue("only its messages", thread.all { it.message.sender == "KN4XYZ" || it.message.recipient == "KN4XYZ" })
        assertTrue(v.findViewById<View>(R.id.thread_clear).isShown)

        stationRow(v, "KN4XYZ").performClick()
        idle()
        assertEquals(TrafficViewModel.ALL, traffic.selected.value)

        stationRow(v, "W4QRP").performClick()
        idle()
        v.findViewById<View>(R.id.thread_clear).performClick()
        idle()
        assertEquals(TrafficViewModel.ALL, traffic.selected.value)
    }

    @Test fun togglesFlipTheirSettings() = screen { _, v ->
        for ((id, key) in listOf(R.id.toggle_autoreply to KEY_AUTOREPLY, R.id.toggle_screen to KEY_SCREEN_ON)) {
            val before = prefs.getBoolean(key, false)
            v.findViewById<View>(id).performClick()
            assertEquals(key, !before, prefs.getBoolean(key, false))
            v.findViewById<View>(id).performClick()
            assertEquals(key, before, prefs.getBoolean(key, false))
        }
    }

    @Test fun digestAndNetsButtonsOpenThoseTabs() = screen { s, v ->
        v.findViewById<View>(R.id.status_digest).performClick()
        idle()
        assertEquals(R.id.navigation_digest, AppScreens.currentDestination(s))
        val t = AppScreens.open(s, R.id.navigation_traffic).requireView()
        t.findViewById<View>(R.id.toggle_nets).performClick()
        idle()
        assertEquals(R.id.navigation_nets, AppScreens.currentDestination(s))
    }

    /** Picks item [id] from the ⋮ menu. */
    private fun menu(v: View, id: Int) {
        v.findViewById<View>(R.id.status_more).performClick()
        val popup = ShadowPopupMenu.getLatestPopupMenu()
        assertNotNull(popup)
        shadowOf(popup).onMenuItemClickListener.onMenuItemClick(popup.menu.findItem(id))
        idle()
    }

    @Test fun moreMenuOpensEachPlace() = screen { s, v0 ->
        val places = mapOf(
            4 to R.id.navigation_monitor,
            7 to R.id.navigation_reports,
            9 to R.id.navigation_library,
            10 to R.id.navigation_nets
        )
        var v = v0
        places.forEach { (item, dest) ->
            menu(v, item)
            assertEquals("menu item $item", dest, AppScreens.currentDestination(s))
            v = AppScreens.open(s, R.id.navigation_traffic).requireView()
        }
        menu(v, 5)
        assertEquals(TrafficViewModel.INBOX, traffic.selected.value)
        menu(v, 11)
        assertEquals(TrafficViewModel.OUTBOX, traffic.selected.value)
        menu(v, 1)
        assertTrue(prefs.getBoolean(KEY_AUTOREPLY, false))
        menu(v, 2)
        assertTrue(prefs.getBoolean(KEY_SCREEN_ON, false))
        menu(v, 12) // mark all read
        menu(v, 6) // heartbeat offset dialog
        menu(v, 3) // audio input picker
    }

    @Test fun withoutACallsignNothingIsQueued() = screen(callsign = null) { _, v ->
        v.findViewById<Chip>(R.id.tpl_heartbeat).performClick()
        type(v, "HELLO")
        assertEquals(emptyList<String>(), queued)
    }

    @Test fun heartbeatAndCqGoToTheQueue() = screen { _, v ->
        v.findViewById<Chip>(R.id.tpl_heartbeat).performClick()
        v.findViewById<Chip>(R.id.tpl_cq).performClick()
        AppScreens.idleUntil(2_000) { queued.size >= 2 }
        assertEquals(listOf("HB", "CQ CQ CQ"), queued)
    }

    @Test fun typedTextGoesToTheSelectedStation() = screen { _, v ->
        stationRow(v, "KN4XYZ").performClick()
        idle()
        type(v, "hello there")
        assertTrue(queued.toString(), queued.any { "KN4XYZ" in it && "HELLO THERE" in it.uppercase() })
    }

    @Test fun aQueryToEveryoneIsAddressedToAllcall() = screen { _, v ->
        type(v, "STATUS?")
        assertTrue(queued.toString(), queued.any { it.contains("@ALLCALL") && it.contains("STATUS?") })
    }

    @Test fun aStoredMessageNeedsAStation() = screen { _, v ->
        type(v, "MSG MEET AT THE BRIDGE")
        assertFalse(queued.toString(), queued.any { "MEET AT THE BRIDGE" in it })
        stationRow(v, "W4QRP").performClick()
        idle()
        type(v, "MSG MEET AT THE BRIDGE")
        assertTrue(queued.toString(), queued.any { "W4QRP" in it && "MEET AT THE BRIDGE" in it })
    }

    @Test fun repeatSendsThreeCopies() = screen { _, v ->
        stationRow(v, "N0DEF").performClick()
        idle()
        v.findViewById<Chip>(R.id.chip_repeat3).isChecked = true
        type(v, "CHECK IN")
        assertEquals(queued.toString(), 3, queued.count { "CHECK IN" in it })
    }
}
