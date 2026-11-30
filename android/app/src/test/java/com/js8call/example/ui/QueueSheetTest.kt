package com.js8call.example.ui

import android.app.Application
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.MainActivity
import com.js8call.example.R
import com.js8call.example.testing.AppScreens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The queue sheet: each waiting send with what it is waiting as, and cancel. */
@RunWith(RobolectricTestRunner::class)
class QueueSheetTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val tx get() = TransmitViewModel.of(app)

    @Before fun setUp() {
        AppScreens.resetSingletons()
    }

    private fun open(s: ActivityScenario<MainActivity>): View {
        var root: View? = null
        s.onActivity { a -> QueueSheet().show(a.supportFragmentManager, QueueSheet.TAG) }
        AppScreens.idle()
        s.onActivity { a -> root = (a.supportFragmentManager.findFragmentByTag(QueueSheet.TAG) as QueueSheet).requireView() }
        return root!!
    }

    /** Binds every row (Robolectric lays out only what fits), as text, detail and whether cancel shows. */
    private fun rows(root: View): List<Triple<String, String, View>> {
        AppScreens.idle()
        val rv = root.findViewById<RecyclerView>(R.id.queue_list)

        @Suppress("UNCHECKED_CAST")
        val adapter = rv.adapter as RecyclerView.Adapter<RecyclerView.ViewHolder>
        // The list works out changes on a background thread: wait until it shows the queue.
        AppScreens.idleUntil(3_000) { adapter.itemCount == tx.queue.value.orEmpty().size }
        return (0 until adapter.itemCount).map { i ->
            val h = adapter.createViewHolder(FrameLayout(root.context), adapter.getItemViewType(i))
            adapter.bindViewHolder(h, i)
            val v = h.itemView
            Triple(
                v.findViewById<TextView>(R.id.queue_text).text.toString(),
                v.findViewById<TextView>(R.id.queue_detail).text.toString(),
                v.findViewById(R.id.queue_cancel)
            )
        }
    }

    @Test fun anEmptyQueueSaysSo() = AppScreens.withApp { s ->
        val root = open(s)
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.queue_empty).visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.cancel_all_button).visibility)
        assertEquals("receiver off: sends wait for it", View.VISIBLE, root.findViewById<View>(R.id.queue_waiting).visibility)
    }

    @Test fun eachSendSaysWhatItIsAndCanBeCancelled() = AppScreens.withApp { s ->
        tx.queueMessage("CQ CQ FN31")
        tx.queueMessage("KN4XYZ HELLO", directed = "KN4XYZ")
        tx.queueMessage("W1AW SNR -10", directed = "W1AW", priority = 1)
        val root = open(s)
        var r = rows(root)
        assertEquals(listOf("W1AW SNR -10", "CQ CQ FN31", "KN4XYZ HELLO"), r.map { it.first })
        assertEquals(app.getString(R.string.queue_auto_reply), r[0].second)
        assertEquals(app.getString(R.string.queue_broadcast), r[1].second)
        assertEquals(app.getString(R.string.queue_to, "KN4XYZ"), r[2].second)
        assertEquals(View.GONE, root.findViewById<View>(R.id.queue_empty).visibility)
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.cancel_all_button).visibility)

        r[1].third.performClick()
        assertEquals(listOf("W1AW SNR -10", "KN4XYZ HELLO"), rows(root).map { it.first })
    }

    @Test fun theSendOnTheAirCannotBeCancelledButTheRestCan() = AppScreens.withApp { s ->
        tx.queueMessage("CQ CQ FN31")
        tx.queueMessage("KN4XYZ HELLO", directed = "KN4XYZ")
        tx.beginTransmission(tx.getNextMessage()!!)
        val root = open(s)
        val r = rows(root)
        val sending = r.first { it.second == app.getString(R.string.queue_sending) }
        assertEquals(View.GONE, sending.third.visibility)
        assertTrue(r.any { it.third.visibility == View.VISIBLE })
        root.findViewById<View>(R.id.cancel_all_button).performClick()
        val left = rows(root)
        assertEquals(listOf(sending.first), left.map { it.first })
        assertFalse("nothing left to cancel", root.findViewById<View>(R.id.cancel_all_button).visibility == View.VISIBLE)
    }
}
