package com.js8call.example.ui

import android.app.Application
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.R
import com.js8call.example.data.ConversationSummary
import com.js8call.example.data.MessageEntity
import com.js8call.example.model.DecodedMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The list rows: decodes, conversation bubbles and the conversation list. */
@RunWith(RobolectricTestRunner::class)
class ListAdaptersTest {
    private val ctx get() = ContextThemeWrapper(ApplicationProvider.getApplicationContext<Application>(), R.style.Theme_JS8Call)

    private fun <T : Any, VH : RecyclerView.ViewHolder> bindAll(adapter: ListAdapter<T, VH>, items: List<T>): List<View> {
        adapter.submitList(items)
        shadowOf(Looper.getMainLooper()).idle()
        val parent = FrameLayout(ctx)
        return (0 until adapter.itemCount).map { i ->
            val h = adapter.createViewHolder(parent, adapter.getItemViewType(i))
            adapter.bindViewHolder(h, i)
            h.itemView
        }
    }

    private fun View.text(id: Int) = findViewById<TextView>(id).text.toString()
    private fun View.shown(id: Int) = findViewById<View>(id).visibility == View.VISIBLE

    @Test fun decodeRows() {
        val a = DecodeListAdapter().apply { myGroups = setOf("@TEAM") }
        var clicked: DecodedMessage? = null
        var longClicked: DecodedMessage? = null
        a.onItemClick = { clicked = it }
        a.onItemLongClick = {
            longClicked = it
            true
        }
        val heard =
            DecodedMessage(
                utc = 1234, snr = -7, dt = 0.3f, frequency = 1500.25f,
                text = "KN4XYZ: CQ", type = 3, quality = 1f, mode = 0, timestamp = 1
            )
        val group = heard.copy(text = "W1AW: @team MEET", snr = 5, timestamp = 2)
        val mine = heard.copy(text = "N0CALL: HI", outgoing = true, timestamp = 3)
        val (r1, r2, r3) = bindAll(a, listOf(heard, group, mine))

        assertEquals("KN4XYZ: CQ", r1.text(R.id.message_text))
        assertEquals("-7 dB", r1.text(R.id.snr_text))
        assertEquals("+0.3 s", r1.text(R.id.dt_text))
        assertEquals("1500.3 Hz", r1.text(R.id.freq_text))
        assertTrue(r1.shown(R.id.snr_indicator))
        val plain = r1.findViewById<TextView>(R.id.message_text).currentTextColor
        assertFalse("a group message stands out", plain == r2.findViewById<TextView>(R.id.message_text).currentTextColor)

        assertEquals("TX", r3.text(R.id.snr_text))
        assertFalse(r3.shown(R.id.snr_indicator))
        assertFalse(r3.shown(R.id.dt_text))

        r1.findViewById<View>(R.id.bubble_container).performClick()
        assertEquals(heard, clicked)
        assertTrue(r2.findViewById<View>(R.id.bubble_container).performLongClick())
        assertEquals(group, longClicked)
        // No long-press handler: the press isn't taken.
        assertFalse(bindAll(DecodeListAdapter(), listOf(heard)).single().findViewById<View>(R.id.bubble_container).performLongClick())
    }

    @Test fun conversationBubbles() {
        val a = MessageBubbleAdapter()
        val unsent = mutableListOf<MessageEntity>()
        var longPressed: MessageEntity? = null
        a.onUnsentClick = { m, _ -> unsent += m }
        a.onMessageLongClick = {
            longPressed = it
            true
        }
        val now = System.currentTimeMillis()
        fun msg(id: Long, conv: String, dir: Int, status: Int = MessageEntity.STATUS_SENT, snr: Int? = null, from: String? = null) =
            MessageEntity(
                id = id,
                conversationId = conv,
                direction = dir,
                senderCallsign = from,
                text = "text $id",
                timestamp = now,
                snr = snr,
                status = status
            )
        val rows = bindAll(
            a,
            listOf(
                msg(1, "@TEAM", MessageEntity.DIRECTION_INCOMING, snr = -12, from = "KN4XYZ"),
                msg(2, "KN4XYZ", MessageEntity.DIRECTION_INCOMING, from = "KN4XYZ"),
                msg(3, "KN4XYZ", MessageEntity.DIRECTION_OUTGOING, MessageEntity.STATUS_PENDING),
                msg(4, "KN4XYZ", MessageEntity.DIRECTION_OUTGOING, MessageEntity.STATUS_SENT),
                msg(5, "KN4XYZ", MessageEntity.DIRECTION_OUTGOING, MessageEntity.STATUS_ACKED),
                msg(6, "KN4XYZ", MessageEntity.DIRECTION_OUTGOING, MessageEntity.STATUS_FAILED),
                msg(7, "KN4XYZ", MessageEntity.DIRECTION_OUTGOING, 99)
            )
        )
        assertEquals("KN4XYZ", rows[0].text(R.id.sender_text))
        assertEquals("-12 dB", rows[0].text(R.id.snr_text))
        assertFalse("no sender line in a one-to-one thread", rows[1].shown(R.id.sender_text))
        assertFalse(rows[1].shown(R.id.snr_text))
        assertTrue("failed says so", rows[5].shown(R.id.status_text))
        assertFalse(rows[3].shown(R.id.status_text))
        assertEquals("Sent", rows[3].findViewById<View>(R.id.status_icon).contentDescription)
        assertEquals("Acknowledged", rows[4].findViewById<View>(R.id.status_icon).contentDescription)

        rows[2].findViewById<View>(R.id.bubble_container).performClick()
        rows[5].findViewById<View>(R.id.bubble_container).performClick()
        assertEquals(listOf(3L, 6L), unsent.map { it.id })
        assertFalse(rows[3].findViewById<View>(R.id.bubble_container).isClickable)
        assertTrue(rows[4].performLongClick())
        assertEquals(5L, longPressed?.id)
    }

    @Test fun conversationList() {
        val a = ConversationListAdapter()
        var opened: ConversationSummary? = null
        a.onItemClick = { opened = it }
        val now = System.currentTimeMillis()
        val day = 24 * 3600_000L
        val rows = bindAll(
            a,
            listOf(
                ConversationSummary("@TEAM", "meet at 5", now, 3),
                ConversationSummary("kn4xyz", "hello", now - day - 3600_000L, 0),
                ConversationSummary("W1AW", "qst", now - 4 * day, 150),
                ConversationSummary("K1ABC", "old", now - 30 * day, 0)
            )
        )
        assertEquals("@", rows[0].text(R.id.avatar_text))
        assertEquals("3", rows[0].text(R.id.unread_badge))
        assertTrue(rows[0].shown(R.id.unread_badge))
        assertEquals("K", rows[1].text(R.id.avatar_text))
        assertFalse(rows[1].shown(R.id.unread_badge))
        assertEquals("99+", rows[2].text(R.id.unread_badge))
        assertTrue(rows[3].text(R.id.timestamp_text).isNotBlank())
        rows[0].performClick()
        assertEquals("@TEAM", opened?.callsign)
    }
}
