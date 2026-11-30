package com.js8call.example.ui

import android.app.Application
import android.content.ClipboardManager
import android.content.DialogInterface
import android.view.View
import android.widget.FrameLayout
import androidx.lifecycle.ViewModelProvider
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.MainActivity
import com.js8call.example.R
import com.js8call.example.service.JS8EngineService
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.idle
import com.js8call.example.testing.ShadowMapLibre
import com.js8call.example.testing.ShadowMapView
import com.js8call.example.testing.ShadowOfflineManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** The decode list on the Monitor screen: a decode's actions, and the header buttons. */
@RunWith(RobolectricTestRunner::class)
@Config(
    instrumentedPackages = ["org.maplibre.android"],
    shadows = [ShadowMapLibre::class, ShadowMapView::class, ShadowOfflineManager::class]
)
class MonitorDecodesTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val queued get() = TransmitViewModel.of(app).queue.value.orEmpty().map { it.message.text }

    @Before fun clean() {
        AppScreens.resetSingletons()
        PreferenceManager.getDefaultSharedPreferences(app).edit().putString("callsign", "N0CALL").putString("grid", "FN31").commit()
    }

    private fun monitor(block: (ActivityScenario<MainActivity>, View) -> Unit) = AppScreens.withApp { s ->
        val v = AppScreens.open(s, R.id.navigation_monitor).requireView()
        s.onActivity { a ->
            val vm = ViewModelProvider(a)[DecodeViewModel::class.java]
            vm.addDecode(1200, -11, 0.2f, 1500f, "KN4XYZ: N0CALL HELLO", 3, 1f, 0, driftMs = 120)
            vm.addOutgoing("N0CALL: KN4XYZ HI", 1400f, 1200)
        }
        idle()
        block(s, v)
    }

    /** Row [i] of the decode list, bound by its own adapter. */
    private fun row(v: View, i: Int): View {
        val rv = v.findViewById<RecyclerView>(R.id.decodes_recycler_view)

        @Suppress("UNCHECKED_CAST")
        val a = rv.adapter as RecyclerView.Adapter<RecyclerView.ViewHolder>
        AppScreens.idleUntil(3_000) { a.itemCount >= 2 }
        return a.createViewHolder(FrameLayout(v.context), a.getItemViewType(i)).also { a.bindViewHolder(it, i) }.itemView
    }

    private fun bubble(v: View, i: Int) = row(v, i).findViewById<View>(R.id.bubble_container)
    private fun clip() = app.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()

    @Test fun aDecodeCanBeCopiedRepliedToOrSyncedTo() = monitor { s, v ->
        bubble(v, 0).performClick()
        idle()
        assertEquals(3, AppScreens.dialog().listView.adapter.count)
        AppScreens.choose(AppScreens.dialog(), 0)
        assertEquals("KN4XYZ: N0CALL HELLO", clip())

        bubble(v, 0).performClick()
        idle()
        AppScreens.choose(AppScreens.dialog(), 2)
        val drift = generateSequence { shadowOf(app).nextStartedService }.first { it.action == JS8EngineService.ACTION_SET_TIME_DRIFT }
        assertEquals(120L, drift.getLongExtra(JS8EngineService.EXTRA_TIME_DRIFT_MS, 0))
        assertTrue(ShadowToast.getTextOfLatestToast().isNotBlank())

        bubble(v, 0).performClick()
        idle()
        AppScreens.choose(AppScreens.dialog(), 1)
        assertEquals(R.id.navigation_conversation, AppScreens.currentDestination(s))
    }

    @Test fun ourOwnSendOffersCopyOnlyAndALongPressCopies() = monitor { _, v ->
        bubble(v, 1).performClick()
        idle()
        assertEquals(1, AppScreens.dialog().listView.adapter.count)
        AppScreens.dialog().dismiss()
        bubble(v, 1).performLongClick()
        assertEquals("N0CALL: KN4XYZ HI", clip())
    }

    @Test fun headerButtonsCallHeartbeatAndClear() = monitor { s, v ->
        v.findViewById<View>(R.id.cq_button)?.performClick()
        v.findViewById<View>(R.id.heartbeat_button)?.performClick()
        AppScreens.idleUntil(3_000) { queued.size >= 2 }
        assertTrue(queued.toString(), queued.any { it.startsWith("CQ") } && queued.any { it == "HB" || it.startsWith("HB") })
        v.findViewById<View>(R.id.clear_button)?.performClick()
        idle()
        AppScreens.press(AppScreens.dialog(), DialogInterface.BUTTON_POSITIVE)
        s.onActivity { a -> assertEquals(0, ViewModelProvider(a)[DecodeViewModel::class.java].getDecodeCount()) }
        v.findViewById<View>(R.id.open_all_activity_button)?.performClick()
        idle()
        assertEquals(R.id.navigation_everything, AppScreens.currentDestination(s))
    }
}
