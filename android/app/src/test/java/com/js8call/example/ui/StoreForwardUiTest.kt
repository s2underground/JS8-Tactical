package com.js8call.example.ui

import android.app.Application
import android.content.DialogInterface
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.chip.Chip
import com.js8call.example.MainActivity
import com.js8call.example.reports.ReportDrafts
import com.js8call.example.storeforward.Held
import com.js8call.example.storeforward.HeldStore
import com.js8call.example.testing.AppScreens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowDialog

/** Store-and-forward on the Messages screen: waiting messages, held and posted lists, posting a report. */
@RunWith(RobolectricTestRunner::class)
class StoreForwardUiTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)
    private val store get() = HeldStore.of(app)

    @Before fun setUp() {
        AppScreens.resetSingletons()
        prefs.edit().putString("callsign", "N0CALL").putString("grid", "FN31").commit()
    }

    private fun screen(s: ActivityScenario<MainActivity>): Fragment {
        var f: Fragment? = null
        s.onActivity { f = AppScreens.host(it).childFragmentManager.primaryNavigationFragment }
        return f!!
    }

    private fun box() = LinearLayout(app).apply { orientation = LinearLayout.VERTICAL }
    private fun texts(b: LinearLayout) = AppScreens.texts(b)
    private fun tap(b: LinearLayout, label: String, index: Int = 0) {
        AppScreens.find<TextView>(b).filter { it.text.toString() == label }[index].performClick()
        AppScreens.idle()
    }

    private fun queued(): List<String> {
        AppScreens.idleUntil(3_000) { TransmitViewModel.of(app).queue.value.orEmpty().isNotEmpty() }
        return TransmitViewModel.of(app).queue.value.orEmpty().map { it.message.text }
    }

    private fun latestDialog() = ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog

    @Test fun nothingWaitingSaysSo() = AppScreens.withApp { s ->
        val b = box()
        StoreForwardUi.renderWaiting(screen(s), b)
        assertTrue(texts(b).any { it.startsWith("None heard.") })
    }

    @Test fun aWaitingMessageCanBeAskedForAndDismissed() = AppScreens.withApp { s ->
        store.addWaiting("KN4XYZ", 12, System.currentTimeMillis())
        val f = screen(s)
        val b = box()
        StoreForwardUi.renderWaiting(f, b)
        assertTrue(texts(b).toString(), "KN4XYZ has message 12 for you" in texts(b))
        tap(b, "Get it")
        assertTrue(queued().toString(), queued().any { "QUERY MSG 12" in it })
        assertNotNull(store.waiting().single().askedMs)
        StoreForwardUi.renderWaiting(f, b)
        assertTrue(texts(b).any { it.startsWith("Asked ") })
        tap(b, "✕")
        assertTrue(store.waiting().isEmpty())
    }

    @Test fun askingAStationOrAGroupForMessages() = AppScreens.withApp { s ->
        prefs.edit().putString("my_groups", "@TEAM, @NET").commit()
        val f = screen(s)
        StoreForwardUi.askForMessages(f)
        AppScreens.idle()
        var d = latestDialog()
        val chips = AppScreens.find<Chip>(d.window!!.decorView).map { it.text.toString() }
        assertEquals(listOf("@TEAM", "@NET", "@ALLCALL"), chips)
        AppScreens.find<Chip>(d.window!!.decorView).first { it.text == "@TEAM" }.performClick()
        AppScreens.press(d, DialogInterface.BUTTON_POSITIVE)
        assertTrue(queued().toString(), queued().any { it == "@TEAM QUERY MSGS" })

        StoreForwardUi.askForMessages(f)
        AppScreens.idle()
        d = latestDialog()
        AppScreens.find<android.widget.EditText>(d.window!!.decorView).single().setText("kn4xyz")
        AppScreens.press(d, DialogInterface.BUTTON_POSITIVE)
        AppScreens.idleUntil(3_000) { TransmitViewModel.of(app).queue.value.orEmpty().size >= 2 }
        val q = TransmitViewModel.of(app).queue.value.orEmpty()
        assertTrue(q.toString(), q.any { it.message.directed == "KN4XYZ" && "QUERY MSGS" in it.message.text })
    }

    @Test fun askingNobodySendsNothing() = AppScreens.withApp { s ->
        StoreForwardUi.askForMessages(screen(s))
        AppScreens.idle()
        AppScreens.press(latestDialog(), DialogInterface.BUTTON_POSITIVE)
        Thread.sleep(200)
        AppScreens.idle()
        assertTrue(TransmitViewModel.of(app).queue.value.orEmpty().isEmpty())
    }

    @Test fun aHeldMessageCanBeViewedSentAndDeleted() = AppScreens.withApp { s ->
        val now = System.currentTimeMillis()
        store.add(Held(id = 0, to = "KN4XYZ", from = "W1AW", text = "MEET AT 5", receivedMs = now, kind = Held.Kind.RELAY))
        val f = screen(s)
        val b = box()
        StoreForwardUi.renderHeld(f, b, Held.Kind.RELAY)
        assertTrue(texts(b).toString(), "For KN4XYZ · from W1AW" in texts(b))
        assertTrue("auto-reply off: says nothing is served", texts(b).any { it.startsWith("Auto-reply is off") })
        assertTrue(texts(b).any { "not" in it && "·" in it })

        tap(b, "View")
        assertTrue(AppScreens.texts(latestDialog().window!!.decorView).contains("MEET AT 5"))
        latestDialog().dismiss()

        tap(b, "Send now")
        assertTrue(queued().toString(), queued().any { "MSG MEET AT 5 FROM W1AW" in it })
        StoreForwardUi.renderHeld(f, b, Held.Kind.RELAY)
        assertTrue(texts(b).toString(), texts(b).any { "picked up" in it })

        tap(b, "Delete")
        AppScreens.press(latestDialog(), DialogInterface.BUTTON_POSITIVE)
        assertTrue(store.all().isEmpty())
        StoreForwardUi.renderHeld(f, b, Held.Kind.RELAY)
        assertTrue("Holding nothing for other stations." in texts(b))
    }

    @Test fun postedReportsShowWhoHadThemAndWhenTheyLapse() = AppScreens.withApp { s ->
        prefs.edit().putBoolean("autoreply_enabled", true).commit()
        val now = System.currentTimeMillis()
        store.add(
            Held(
                id = 0,
                to = "@TEAM",
                from = "N0CALL",
                text = "#SITREP S:GREEN",
                receivedMs = now - 1000,
                kind = Held.Kind.POSTED,
                expiresMs = now - 1,
                deliveredTo = setOf("KN4XYZ", "W1AW")
            )
        )
        val b = box()
        StoreForwardUi.renderHeld(screen(s), b, Held.Kind.POSTED)
        assertFalse(texts(b).any { it.startsWith("Auto-reply is off") })
        assertTrue(texts(b).toString(), "Posted for @TEAM" in texts(b))
        val status = texts(b).first { it.contains("no longer offered") }
        assertTrue(status, "sent to 2: KN4XYZ W1AW" in status)
        assertFalse("no send button for a posted report", "Send now" in texts(b))

        store.all().forEach { store.delete(it.id) }
        StoreForwardUi.renderHeld(screen(s), b, Held.Kind.POSTED)
        assertTrue(texts(b).any { it.startsWith("No reports posted.") })
    }

    @Test fun aReportsPostedStatusLine() {
        assertNull(StoreForwardUi.postedStatus(app, "r1"))
        val now = System.currentTimeMillis()
        val h = store.add(
            Held(id = 0, to = "@TEAM", from = "N0CALL", text = "#SITREP", receivedMs = now, kind = Held.Kind.POSTED, reportId = "r1")
        )
        val line = StoreForwardUi.postedStatus(app, "r1")!!
        assertTrue(line, line.startsWith("Posted for @TEAM as message ${h.id}, until removed · "))
        store.update(h.copy(expiresMs = now + 3_600_000L, deliveredTo = setOf("KN4XYZ")))
        assertTrue(StoreForwardUi.postedStatus(app, "r1")!!.contains("sent to 1: KN4XYZ"))
        store.update(h.copy(expiresMs = now - 1))
        assertEquals("Posted for @TEAM, no longer offered", StoreForwardUi.postedStatus(app, "r1"))
    }

    @Test fun postingAReportForPickup() = AppScreens.withApp { s ->
        prefs.edit().putString("my_groups", "@TEAM").commit()
        val f = screen(s)
        var done = 0
        val draft = ReportDrafts.Draft(id = "r7", kind = "SITREP", values = mapOf("S" to "GREEN"))

        // Empty: nothing to post.
        val before = ShadowDialog.getShownDialogs().size
        StoreForwardUi.postDialog(f, ReportDrafts.Draft(id = "r0", kind = "SITREP"), onDone = { done++ })
        AppScreens.idle()
        assertEquals(before, ShadowDialog.getShownDialogs().size)

        // First time: what posting means, once.
        StoreForwardUi.postDialog(f, draft) { done++ }
        AppScreens.idle()
        AppScreens.press(latestDialog(), DialogInterface.BUTTON_POSITIVE)
        assertTrue(store.postNoticeShown)
        val post = latestDialog()
        val texts = AppScreens.texts(post.window!!.decorView)
        assertTrue(texts.toString(), texts.any { "#SITREP S:GREEN" in it })
        AppScreens.find<Chip>(post.window!!.decorView).first { it.text == "6 hours" }.performClick()
        AppScreens.press(post, DialogInterface.BUTTON_POSITIVE)
        val h = store.postedFor("r7")!!
        assertEquals("@TEAM", h.to)
        assertEquals("N0CALL", h.from)
        assertEquals(Held.Kind.POSTED, h.kind)
        assertEquals(6 * 3600_000L, h.expiresMs!! - h.receivedMs)
        assertEquals(1, done)

        // Again: update it, then stop offering it.
        StoreForwardUi.postDialog(f, draft) { done++ }
        AppScreens.idle()
        AppScreens.press(latestDialog(), DialogInterface.BUTTON_POSITIVE)
        assertNotNull(store.postedFor("r7"))
        assertEquals(1, store.all().size)
        StoreForwardUi.postDialog(f, draft) { done++ }
        AppScreens.idle()
        AppScreens.press(latestDialog(), DialogInterface.BUTTON_NEUTRAL)
        assertNull(store.postedFor("r7"))
        assertEquals(3, done)
    }

    @Test fun aReportToOneStationIsPostedForThatStation() = AppScreens.withApp { s ->
        store.postNoticeShown = true
        StoreForwardUi.postDialog(
            screen(s),
            ReportDrafts.Draft(id = "r9", kind = "SITREP", to = "kn4xyz/p", values = mapOf("S" to "RED"))
        ) {
        }
        AppScreens.idle()
        AppScreens.find<Chip>(latestDialog().window!!.decorView).first { it.text == "until removed" }.performClick()
        AppScreens.press(latestDialog(), DialogInterface.BUTTON_POSITIVE)
        val h = store.postedFor("r9")!!
        assertEquals(Held.base("KN4XYZ/P"), h.to)
        assertNull(h.expiresMs)
    }
}
