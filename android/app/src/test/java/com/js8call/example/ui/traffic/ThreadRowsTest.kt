package com.js8call.example.ui.traffic

import android.app.Application
import android.content.ClipboardManager
import android.content.DialogInterface
import android.view.View
import android.widget.TextView
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.MainActivity
import com.js8call.example.R
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.idle
import com.js8call.example.testing.ShadowMapLibre
import com.js8call.example.testing.ShadowMapView
import com.js8call.example.testing.ShadowOfflineManager
import com.js8call.example.ui.TransmitViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The message cards on Traffic: complete, gaps, reports, to-me, our own sends, and their actions. */
@RunWith(RobolectricTestRunner::class)
@Config(
    instrumentedPackages = ["org.maplibre.android"],
    shadows = [ShadowMapLibre::class, ShadowMapView::class, ShadowOfflineManager::class]
)
class ThreadRowsTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)
    private val traffic get() = TrafficViewModel.of(app)
    private val queued get() = TransmitViewModel.of(app).queue.value.orEmpty().map { it.message.text }

    @Before fun clean() = AppScreens.resetSingletons()

    private fun screen(block: (ActivityScenario<MainActivity>, View) -> Unit) {
        prefs.edit().putString("callsign", "N0CALL").putString("grid", "FN31").commit()
        AppScreens.withApp { s ->
            // Frames that arrive while the saved history loads wait for it; let it finish first.
            AppScreens.idleUntil(5_000) { traffic.historyLoaded.value == true }
            traffic.loadDemo()
            // A message for this station, one whose start was missed, and one of our own sends.
            traffic.addFrame(1200, -5, 1700f, "KN4XYZ: N0CALL HOW COPY", 3, 0)
            traffic.addFrame(1200, -9, 2400f, "LOST THE START OF THIS", 4, 0)
            traffic.addFrame(1200, -9, 2400f, " MESSAGE", 2, 0)
            traffic.addOutgoing("KN4XYZ HELLO THERE", 1500f)
            traffic.addOutgoing("W4QRP>KF4MNO>CAN YOU HEAR ME", 1500f)
            // The picture is rebuilt shortly after a burst of frames.
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
            idle()
            block(s, AppScreens.open(s, R.id.navigation_traffic).requireView())
        }
    }

    /** Every card, bound by the list's own adapter (Robolectric lays out only the rows that fit). */
    private fun cards(v: View): List<View> {
        val list = v.findViewById<RecyclerView>(R.id.thread_list)

        @Suppress("UNCHECKED_CAST")
        val adapter = list.adapter as ThreadAdapter
        AppScreens.idleUntil(3_000) { adapter.currentList == traffic.thread.value }
        return (0 until adapter.itemCount).map { i ->
            adapter.createViewHolder(list, adapter.getItemViewType(i)).also { adapter.bindViewHolder(it, i) }.itemView
        }
    }

    private fun View.textOf(id: Int) = findViewById<TextView>(id)?.text?.toString()
    private fun View.shows(id: Int) = findViewById<View>(id)?.visibility == View.VISIBLE
    private fun incoming(v: View) = cards(v).filter { it.findViewById<View>(R.id.card_body) != null }
    private fun outgoing(v: View) = cards(v).filter { it.findViewById<View>(R.id.out_body) != null }

    @Test fun completeMessagesGapsAndReports() = screen { _, v ->
        val cards = incoming(v)
        assertTrue(cards.any { it.textOf(R.id.card_status) == "Complete" })
        assertTrue("a gap shows", cards.any { it.textOf(R.id.card_status)?.contains("missing") == true && it.shows(R.id.card_actions) })
        assertTrue(cards.any { it.textOf(R.id.card_status) == "Start missing" })
        val salute = cards.first { it.textOf(R.id.card_report_badge) == "SALUTE" }
        assertTrue("a complete report shows as fields", salute.shows(R.id.card_report_fields))
        assertFalse(salute.shows(R.id.card_body))
        assertTrue(cards.any { it.textOf(R.id.card_to) == "→ YOU" })
        assertTrue(cards.any { it.textOf(R.id.card_copies)?.isNotBlank() == true && it.shows(R.id.card_copies) })
    }

    @Test fun aMessageOpenedFromTheDigestIsBroughtIntoViewAndOutlined() = screen { _, v ->
        // 11-30: tapping a Digest line opened the station's thread at its newest message.
        val list = v.findViewById<RecyclerView>(R.id.thread_list)
        val adapter = list.adapter as ThreadAdapter
        val lm = list.layoutManager as androidx.recyclerview.widget.LinearLayoutManager
        traffic.select(TrafficViewModel.ALL)
        AppScreens.idleUntil(3_000) { adapter.currentList == traffic.thread.value }
        // The oldest message: the thread opens at the newest, so it starts out of view.
        val target = adapter.currentList.filterIsInstance<TrafficViewModel.ThreadItem.Incoming>().first()
        traffic.select(TrafficViewModel.ALL, target.message.id)
        AppScreens.idleUntil(3_000) { adapter.highlightId == target.message.id }
        assertEquals(target.message.id, adapter.highlightId)
        assertEquals("the focus is used once", null, traffic.focusMessageId)
        idle()
        // By id: every refresh of the thread makes new row objects.
        val idx = adapter.currentList.indexOfFirst {
            it is TrafficViewModel.ThreadItem.Incoming && it.message.id == target.message.id
        }
        assertTrue("still in the thread", idx >= 0)
        assertTrue(
            "$idx in ${lm.findFirstVisibleItemPosition()}..${lm.findLastVisibleItemPosition()}",
            idx in lm.findFirstVisibleItemPosition()..lm.findLastVisibleItemPosition()
        )
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(4_500))
        idle()
        assertEquals("the outline clears after a few seconds", null, adapter.highlightId)
    }

    @Test fun ourOwnSendsShowWhoTheyWentTo() = screen { _, v ->
        val out = outgoing(v)
        assertTrue(out.map { it.textOf(R.id.out_to) }.toString(), out.any { it.textOf(R.id.out_to) == "You → KN4XYZ" })
        assertTrue(
            "a relay sits in the target's thread",
            out.any {
                it.textOf(R.id.out_to) == "You → KF4MNO" &&
                    it.textOf(R.id.out_body)!!.startsWith("via W4QRP")
            }
        )
    }

    @Test fun aGapCanBeAskedForAgain() = screen { _, v ->
        incoming(v).first { it.shows(R.id.card_actions) }.findViewById<View>(R.id.card_resend).performClick()
        AppScreens.idleUntil(3_000) { queued.any { "AGN?" in it } }
        assertTrue(queued.toString(), queued.any { "AGN?" in it })
    }

    @Test fun aLongPressShowsTheRawFrames() = screen { _, v ->
        incoming(v).first { it.textOf(R.id.card_status) == "Start missing" }.performLongClick()
        idle()
        val text = AppScreens.texts(AppScreens.dialog().window!!.decorView).joinToString("\n")
        assertTrue(text, "LOST THE START OF THIS" in text && "1." in text)
    }

    @Test fun aSentMessageCanBeSentAgainCopiedOrEdited() = screen { _, v ->
        val mine = { outgoing(v).first { it.textOf(R.id.out_to) == "You → KN4XYZ" } }
        mine().findViewById<View>(R.id.out_card).performClick()
        idle()
        AppScreens.press(AppScreens.dialog(), DialogInterface.BUTTON_POSITIVE)
        AppScreens.idleUntil(3_000) { queued.any { "HELLO THERE" in it } }
        assertTrue(queued.toString(), queued.any { "HELLO THERE" in it })

        mine().findViewById<View>(R.id.out_card).performLongClick()
        idle()
        AppScreens.press(AppScreens.dialog(), DialogInterface.BUTTON_NEUTRAL)
        val clip = app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        assertTrue(clip, "HELLO THERE" in clip)

        mine().findViewById<View>(R.id.out_card).performClick()
        idle()
        AppScreens.press(AppScreens.dialog(), DialogInterface.BUTTON_NEGATIVE)
        assertEquals(TrafficViewModel.ALL, traffic.selected.value)
    }
}
