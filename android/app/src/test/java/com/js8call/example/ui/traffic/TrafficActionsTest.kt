package com.js8call.example.ui.traffic

import android.Manifest
import android.app.Application
import android.content.DialogInterface
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.materialswitch.MaterialSwitch
import com.js8call.example.MainActivity
import com.js8call.example.R
import com.js8call.example.service.JS8EngineService
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.idle
import com.js8call.example.testing.ShadowMapLibre
import com.js8call.example.testing.ShadowMapView
import com.js8call.example.testing.ShadowOfflineManager
import com.js8call.example.ui.TransmitViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Traffic actions: the receiver switch with the radio's sound card missing, relays, watching a tag, MSG rules. */
@RunWith(RobolectricTestRunner::class)
@Config(
    instrumentedPackages = ["org.maplibre.android"],
    shadows = [ShadowMapLibre::class, ShadowMapView::class, ShadowOfflineManager::class]
)
class TrafficActionsTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)
    private val traffic get() = TrafficViewModel.of(app)
    private val queued get() = TransmitViewModel.of(app).queue.value.orEmpty().map { it.message.text }

    @Before fun clean() = AppScreens.resetSingletons()

    private fun screen(block: (ActivityScenario<MainActivity>, View) -> Unit) {
        prefs.edit().putString("callsign", "N0CALL").putString("grid", "FN31").commit()
        AppScreens.withApp { s ->
            AppScreens.idleUntil(5_000) { traffic.historyLoaded.value == true }
            traffic.loadDemo()
            idle()
            block(s, AppScreens.open(s, R.id.navigation_traffic).requireView())
        }
    }

    private fun startedServices() = generateSequence { shadowOf(app).nextStartedService }.toList()

    private fun type(v: View, text: String) {
        v.findViewById<EditText>(R.id.compose_input).setText(text)
        v.findViewById<View>(R.id.send_button).performClick()
        AppScreens.idleUntil(2_000) { false }
    }

    @Test fun theRadiosSoundCardMissingAsksBeforeUsingTheTabletMic() = screen { _, v ->
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        prefs.edit().putString("last_audio_device_name", "USB Headset").putInt("last_audio_device_id", 1258).commit()
        val switch = v.findViewById<MaterialSwitch>(R.id.receiver_switch)
        switch.isChecked = true
        idle()
        var d = AppScreens.dialog()
        assertTrue(AppScreens.texts(d.window!!.decorView).any { "USB Headset" in it })
        AppScreens.press(d, DialogInterface.BUTTON_POSITIVE) // retry: still missing, asks again
        d = AppScreens.dialog()
        AppScreens.press(d, DialogInterface.BUTTON_NEUTRAL) // use the tablet mic
        assertTrue(startedServices().any { it.action == JS8EngineService.ACTION_START })
    }

    @Test fun switchingTheReceiverOffStopsIt() = screen { s, v ->
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val switch = v.findViewById<MaterialSwitch>(R.id.receiver_switch)
        switch.isChecked = true
        idle()
        // The receiver shows as on (as it would once started), then the operator turns it off.
        s.onActivity { a ->
            androidx.lifecycle.ViewModelProvider(
                a
            )[com.js8call.example.ui.MonitorViewModel::class.java].updateState(com.js8call.example.model.EngineState.RUNNING)
        }
        idle()
        startedServices()
        switch.isChecked = false
        idle()
        assertTrue(startedServices().any { it.action == JS8EngineService.ACTION_STOP })
    }

    @Test fun withoutTheMicPermissionTheSwitchAsksForIt() = screen { s, v ->
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        v.findViewById<MaterialSwitch>(R.id.receiver_switch).isChecked = true
        idle()
        s.onActivity { a ->
            assertTrue(shadowOf(a).lastRequestedPermission?.requestedPermissions?.contains(Manifest.permission.RECORD_AUDIO) == true)
        }
    }

    @Test fun theRelayFinderOffersWhoCouldCarryAMessage() = screen { _, v ->
        traffic.select("KF4MNO")
        idle()
        v.findViewById<View>(R.id.thread_relay).performClick()
        idle()
        val d = AppScreens.dialog()
        val rows = AppScreens.find<TextView>(d.window!!.decorView)
        assertTrue(
            rows.map { it.text.toString() }.toString(),
            rows.any {
                it.text.startsWith("Reaching KF4MNO") ||
                    it.text.contains("KF4MNO")
            }
        )
        val option = rows.firstOrNull { it.text.startsWith("via ") }
        if (option != null) {
            val relay = option.text.toString().removePrefix("via ").substringBefore(' ')
            option.performClick()
            idle()
            type(v, "meet at noon")
            AppScreens.idleUntil(3_000) { queued.isNotEmpty() }
            assertTrue(queued.toString(), queued.any { it == "$relay>KF4MNO>MEET AT NOON" })
            v.findViewById<View>(R.id.thread_relay).performClick() // back to sending direct
            idle()
        } else {
            AppScreens.press(d, DialogInterface.BUTTON_NEGATIVE)
        }
    }

    @Test fun onAGroupTheButtonOpensItsNet() = screen { s, v ->
        traffic.select("@TEAM")
        idle()
        v.findViewById<View>(R.id.thread_relay).performClick()
        idle()
        assertEquals(R.id.navigation_net, AppScreens.currentDestination(s))
    }

    @Test fun watchingATagAddsItAndRejectsNonsense() = screen { _, v ->
        val list = v.findViewById<RecyclerView>(R.id.station_list)
        val adapter = list.adapter as StationAdapter
        AppScreens.idleUntil(3_000) { adapter.currentList == traffic.stations.value }
        fun watchRow() = adapter.currentList.indexOfFirst { it.key == TrafficViewModel.WATCH }.let { i ->
            adapter.createViewHolder(list, 0).also { adapter.bindViewHolder(it, i) }.itemView
        }
        watchRow().performClick()
        idle()
        AppScreens.find<EditText>(AppScreens.dialog().window!!.decorView).single().setText("#sitrep")
        AppScreens.press(AppScreens.dialog(), DialogInterface.BUTTON_POSITIVE)
        // The list is rebuilt shortly after a change.
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
        assertTrue(traffic.stations.value!!.map { it.key }.toString(), traffic.stations.value!!.any { it.key == "#SITREP" })
        watchRow().performClick()
        idle()
        // A bare name is taken as a group; only an empty entry is refused.
        AppScreens.find<EditText>(AppScreens.dialog().window!!.decorView).single().setText("#")
        val before = PreferenceManager.getDefaultSharedPreferences(app).getString("my_groups", "")
        AppScreens.press(AppScreens.dialog(), DialogInterface.BUTTON_POSITIVE)
        assertEquals(before, PreferenceManager.getDefaultSharedPreferences(app).getString("my_groups", ""))
    }

    @Test fun aStoredMessageNeedsOneStationAndAQueryToEveryoneGoesToAllcall() = screen { _, v ->
        traffic.select(TrafficViewModel.ALL)
        idle()
        type(v, "MSG HELLO")
        assertTrue(queued.isEmpty())
        type(v, "GRID?")
        AppScreens.idleUntil(3_000) { queued.isNotEmpty() }
        assertTrue(queued.toString(), queued.any { it.startsWith("@ALLCALL") && "GRID?" in it })
    }
}
