package com.js8call.example.ui

import android.app.Application
import android.content.DialogInterface
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.edit
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.MainActivity
import com.js8call.example.R
import com.js8call.example.storeforward.HeldStore
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.idle
import com.js8call.example.testing.ShadowMapLibre
import com.js8call.example.testing.ShadowMapView
import com.js8call.example.testing.ShadowOfflineManager
import com.js8call.example.ui.net.NetFragment
import com.js8call.example.ui.onboarding.RoleChooser
import com.js8call.example.ui.traffic.TrafficViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * An SDR dongle as the receiver: the app tunes it, so nobody is told to set a radio, and with no
 * transmitter the screens leave out everything that sends. It all comes back with the radio.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    qualifiers = "w360dp-h700dp-port-xxhdpi",
    instrumentedPackages = ["org.maplibre.android"],
    shadows = [ShadowMapLibre::class, ShadowMapView::class, ShadowOfflineManager::class]
)
class SdrModeTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)

    @Before fun setUp() {
        AppScreens.resetSingletons()
        prefs.edit(commit = true) {
            putString("callsign", "N0CALL")
            putString("grid", "FN31")
        }
        rig("rtl_sdr")
    }

    private fun rig(type: String) = prefs.edit(commit = true) {
        putBoolean("rig_control_enabled", type != "none")
        putString("rig_type", type)
    }

    private fun screen(dest: Int, block: (ActivityScenario<MainActivity>, View) -> Unit) = AppScreens.withApp { s ->
        AppScreens.idleUntil(5_000) { TrafficViewModel.of(app).historyLoaded.value == true }
        TrafficViewModel.of(app).loadDemo()
        idle()
        block(s, AppScreens.open(s, dest).requireView())
    }

    private fun View.shows(id: Int) = findViewById<View>(id).isShown

    private fun notice(s: ActivityScenario<MainActivity>): String {
        var text = ""
        s.onActivity { text = it.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)?.text?.toString().orEmpty() }
        return text
    }

    /** Picks a band; returns the picker's texts. */
    private fun pickBand(v: View): List<String> {
        v.findViewById<View>(R.id.status_frequency).performClick()
        idle()
        val d = AppScreens.dialog()
        val title = AppScreens.texts(d.window!!.decorView)
        AppScreens.choose(d, 1)
        return title
    }

    @Test fun pickingABandDoesNotAskToSetARadio() {
        for (sdr in listOf("rtl_sdr", "airspy_hf")) {
            AppScreens.resetSingletons()
            rig(sdr)
            assertTrue(RadioControls.canTuneRadio(app))
            screen(R.id.navigation_traffic) { s, v ->
                val title = pickBand(v)
                assertTrue(title.toString(), app.getString(R.string.monitor_radio_frequency) in title)
                assertFalse(AppScreens.idleUntil(1_000) { notice(s).startsWith("Now set your radio to") })
            }
        }
    }

    @Test fun aRadioTheAppCannotTuneStillGetsTheNotice() {
        rig("rts_ptt")
        assertFalse(RadioControls.canTuneRadio(app))
        screen(R.id.navigation_traffic) { s, v ->
            val title = pickBand(v)
            assertTrue(title.toString(), app.getString(R.string.band_pick_title_manual) in title)
            assertTrue(notice(s), AppScreens.idleUntil { notice(s).startsWith("Now set your radio to") })
        }
    }

    @Test fun netsDoesNotSayThereIsNoRigControl() = screen(R.id.navigation_nets) { _, v ->
        assertFalse(AppScreens.hasText(v, app.getString(R.string.nets_no_cat)))
    }

    @Test fun trafficHidesTheSendControlsUntilTheRadioIsBack() = screen(R.id.navigation_traffic) { _, v ->
        val waterfall = v.findViewById<WaterfallView>(R.id.traffic_waterfall)
        assertFalse(v.shows(R.id.compose_container))
        assertFalse(v.shows(R.id.tpl_row))
        assertTrue(waterfall.receiveOnly)

        // Switched in the audio input list, with Traffic still on screen
        rig("hamlib_usb")
        idle()
        assertTrue(v.shows(R.id.compose_container))
        assertTrue(v.shows(R.id.tpl_row))
        assertFalse(waterfall.receiveOnly)
    }

    @Test fun aListenerGetsNoBannerOfferingTheSendControls() {
        prefs.edit(commit = true) { putString(RoleChooser.KEY, RoleChooser.LISTENER) }
        screen(R.id.navigation_traffic) { _, v ->
            assertFalse(AppScreens.find<TextView>(v).any { it.isShown && "send controls" in it.text })
            assertFalse(v.shows(R.id.compose_container))
            rig("none")
            idle()
            assertTrue(AppScreens.find<TextView>(v).any { it.isShown && "send controls" in it.text })
            assertFalse(v.shows(R.id.compose_container))
        }
    }

    @Test fun aStationHasNoRelayFinderButAGroupKeepsItsNet() = screen(R.id.navigation_traffic) { _, v ->
        TrafficViewModel.of(app).select("KF4MNO")
        idle()
        assertFalse(v.shows(R.id.thread_relay))
        TrafficViewModel.of(app).select("@TEAM")
        idle()
        assertTrue(v.shows(R.id.thread_relay))
    }

    @Test fun incompleteMessagesOfferNoResend() = screen(R.id.navigation_traffic) { _, v ->
        val list = v.findViewById<RecyclerView>(R.id.thread_list)
        fun resends() = AppScreens.all(list).count { it.id == R.id.card_resend && it.isShown }
        AppScreens.idleUntil(3_000) { list.childCount > 0 }
        // Lay out every card, so none is missed off screen
        fun layOutAll() {
            list.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(20_000, View.MeasureSpec.EXACTLY)
            )
            list.layout(0, 0, 1080, 20_000)
            idle()
        }
        layOutAll()
        assertEquals(0, resends())
        rig("none")
        idle()
        layOutAll()
        assertTrue(resends() > 0)
    }

    @Config(qualifiers = "sw800dp-w1280dp-h800dp-land-xhdpi")
    @Test
    fun onATabletTheNetsPillStaysAndTheAutoReplyPillGoes() = screen(R.id.navigation_traffic) { _, v ->
        assertTrue(v.shows(R.id.toggle_nets))
        assertFalse(v.shows(R.id.toggle_autoreply))
        rig("none")
        idle()
        assertTrue(v.shows(R.id.toggle_autoreply))
    }

    @Test fun touchingTheOpenWaterfallLeavesTheTxOffsetAlone() {
        val w = WaterfallView(app)
        var moved = false
        w.onOffsetChanged = { moved = true }
        w.receiveOnly = true
        w.layout(0, 0, 400, 200)
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            w.dispatchTouchEvent(MotionEvent.obtain(0L, 0L, action, 100f, 50f, 0))
        }
        assertFalse(moved)
    }

    @Test fun otherScreensHaveNothingToSendWith() = screen(R.id.navigation_everything) { s, everything ->
        for (id in listOf(R.id.compose_container, R.id.speed_chip)) assertFalse(everything.shows(id))
        val thread = AppScreens.open(s, R.id.navigation_conversation, android.os.Bundle().apply { putString("callsign", "KN4XYZ") })
        for (id in listOf(R.id.compose_container, R.id.speed_chip)) assertFalse(thread.requireView().shows(id))
        assertFalse(AppScreens.open(s, R.id.navigation_messages).requireView().shows(R.id.new_message_fab))
        assertFalse(AppScreens.open(s, R.id.navigation_monitor).requireView().shows(R.id.telemetry_separator))

        val args = android.os.Bundle().apply { putString(NetFragment.ARG_GROUP, "@TEAM") }
        val net = AppScreens.texts(AppScreens.open(s, R.id.navigation_net, args).requireView())
        for (send in listOf(R.string.net_call_net, R.string.net_roll_call, R.string.net_ack, R.string.net_ping)) {
            assertFalse(app.getString(send), app.getString(send) in net)
        }
        assertTrue(app.getString(R.string.net_expected) in net)
    }

    @Test fun aMessageWaitingElsewhereIsListedWithoutAGetButton() = screen(R.id.navigation_messages) { s, _ ->
        HeldStore.of(app).addWaiting("KN4XYZ", 42, System.currentTimeMillis())
        var f: androidx.fragment.app.Fragment? = null
        s.onActivity { f = AppScreens.host(it).childFragmentManager.primaryNavigationFragment }
        val box = LinearLayout(app)
        StoreForwardUi.renderWaiting(f!!, box)
        val texts = AppScreens.texts(box)
        assertTrue(texts.toString(), app.getString(R.string.sf_waiting_line, "KN4XYZ", 42) in texts)
        assertFalse(app.getString(R.string.sf_get) in texts)
        assertFalse(app.getString(R.string.sf_ask) in texts)
    }

    @Test fun aReportCannotBeQueuedAndTheAppSaysWhy() = screen(R.id.navigation_traffic) { s, _ ->
        var ready = true
        s.onActivity { ready = AppScreens.host(it).childFragmentManager.primaryNavigationFragment!!.readyToSend() }
        assertFalse(ready)
        // Notices queue: a permission one from the start of the app can come first
        assertTrue(notice(s), AppScreens.idleUntil { notice(s) == app.getString(R.string.rtlsdr_receive_only) })
    }

    @Test fun settingsLeaveOutWhatOnlyARadioUses() = AppScreens.withApp { s ->
        val f = AppScreens.open(s, R.id.navigation_settings) as PreferenceFragmentCompat
        fun seen(key: String) = f.findPreference<Preference>(key)!!.isVisible
        val radioOnly = listOf(
            "transmit_mode",
            "rigctld_host",
            "hamlib_usb_category",
            "cm108_category",
            "qmx_category",
            "heartbeat_category"
        )
        idle()
        for (key in radioOnly) assertFalse(key, seen(key))
        for (key in listOf("rig_type", "rtlsdr_gain", "audio_device", "interference_watch")) assertTrue(key, seen(key))

        // Another Rig Type brings them back
        val type = f.findPreference<ListPreference>("rig_type")!!
        assertTrue(type.callChangeListener("hamlib_usb"))
        type.value = "hamlib_usb"
        idle()
        for (key in radioOnly) assertTrue(key, seen(key))
    }

    @Test fun goingBackToTheRadioInTheAudioListUpdatesSettings() {
        rig("hamlib_usb")
        AppScreens.withApp { s ->
            var a: MainActivity? = null
            s.onActivity { a = it }
            SdrOffer.confirm(a!!, SdrOffer.Found("rtl_sdr", "RTL-SDR"))
            AppScreens.press(AppScreens.dialog(), DialogInterface.BUTTON_POSITIVE)
            val f = AppScreens.open(s, R.id.navigation_settings) as PreferenceFragmentCompat
            idle()
            assertFalse(f.findPreference<Preference>("transmit_mode")!!.isVisible)
            f.findPreference<Preference>("audio_device")!!.performClick()
            idle()
            val list = AppScreens.dialog().listView
            AppScreens.choose(AppScreens.dialog(), list.adapter.count - 1) // "Back to the radio"
            AppScreens.press(AppScreens.dialog(), DialogInterface.BUTTON_POSITIVE)
            idle()
            assertEquals("hamlib_usb", f.findPreference<ListPreference>("rig_type")!!.value)
            assertTrue(f.findPreference<Preference>("transmit_mode")!!.isVisible)
        }
    }
}
