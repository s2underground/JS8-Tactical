package com.js8call.example.ui

import android.app.Application
import android.content.Intent
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.PopupMenu
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.js8call.example.AppBroadcasts
import com.js8call.example.MainActivity
import com.js8call.example.R
import com.js8call.example.data.MessageRepository
import com.js8call.example.service.JS8EngineService
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.idle
import com.js8call.example.testing.ShadowMapLibre
import com.js8call.example.testing.ShadowMapView
import com.js8call.example.testing.ShadowOfflineManager
import com.js8call.example.util.argBundle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPopupMenu

/** A conversation's compose bar: Enter sends, commands from the menu, MSG, the queue chip, unsent bubbles. */
@RunWith(RobolectricTestRunner::class)
@Config(
    instrumentedPackages = ["org.maplibre.android"],
    shadows = [ShadowMapLibre::class, ShadowMapView::class, ShadowOfflineManager::class]
)
class ConversationComposeTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val tx get() = TransmitViewModel.of(app)
    private val queued get() = tx.queue.value.orEmpty().map { it.message.text }

    @Before fun setUp() {
        AppScreens.resetSingletons()
        PreferenceManager.getDefaultSharedPreferences(app).edit().putString("callsign", "N0CALL").putString("grid", "FN31").commit()
        runBlocking { MessageRepository.getInstance(app).deleteAllMessages() }
    }

    private fun thread(block: (ActivityScenario<MainActivity>, View) -> Unit) = AppScreens.withApp { s ->
        block(s, AppScreens.open(s, R.id.navigation_conversation, argBundle("callsign", "KN4XYZ")).requireView())
    }

    private fun waitQueued(n: Int) = AppScreens.idleUntil(3_000) { queued.size >= n }

    private fun pickCommand(v: View, id: Int) {
        v.findViewById<View>(R.id.command_button).performClick()
        idle()
        val popup: PopupMenu = ShadowPopupMenu.getLatestPopupMenu()
        shadowOf(popup).onMenuItemClickListener.onMenuItemClick(popup.menu.findItem(id))
        idle()
    }

    @Test fun enterSendsAndAnEmptyBarSendsNothing() = thread { _, v ->
        val input = v.findViewById<EditText>(R.id.compose_input)
        v.findViewById<View>(R.id.send_button).performClick()
        input.setText("hello there")
        input.onEditorAction(EditorInfo.IME_ACTION_SEND)
        waitQueued(1)
        assertTrue(queued.toString(), queued.any { "HELLO THERE" in it.uppercase() })
        assertEquals("", input.text.toString())
        input.setText("second")
        input.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        idle()
    }

    @Test fun textJs8CannotCarryIsRefused() = thread { _, v ->
        val input = v.findViewById<EditText>(R.id.compose_input)
        input.setText("ünïcödé ✓")
        v.findViewById<View>(R.id.send_button).performClick()
        Thread.sleep(200)
        idle()
        assertTrue(queued.isEmpty())
        assertEquals("kept for editing", "ünïcödé ✓", input.text.toString())
    }

    @Test fun commandsFromTheMenu() = thread { _, v ->
        pickCommand(v, R.id.cmd_snr)
        pickCommand(v, R.id.cmd_grid)
        waitQueued(2)
        assertTrue(queued.toString(), queued.any { "SNR?" in it } && queued.any { "GRID?" in it })
    }

    @Test fun msgStoresTheTypedText() = thread { _, v ->
        pickCommand(v, R.id.cmd_msg) // nothing typed: a prompt, nothing sent
        Thread.sleep(200)
        idle()
        assertTrue(queued.isEmpty())
        v.findViewById<EditText>(R.id.compose_input).setText("call me at 1800")
        pickCommand(v, R.id.cmd_msg)
        waitQueued(1)
        assertTrue(queued.toString(), queued.any { "MSG CALL ME AT 1800" in it.uppercase() })
    }

    @Test fun anAckFromTheStationGivesTheMessageItsDoubleTick() = thread { _, v ->
        fun ticks() = AppScreens.find<ImageView>(v).filter { it.id == R.id.status_icon }.map { it.contentDescription?.toString() }
        v.findViewById<EditText>(R.id.compose_input).setText("call me at 1800")
        pickCommand(v, R.id.cmd_msg)
        waitQueued(1)
        // On the air and finished.
        tx.beginTransmission(tx.getNextMessage()!!)
        tx.transmissionComplete()
        assertTrue("one tick: ${ticks()}", AppScreens.idleUntil(3_000) { ticks() == listOf(app.getString(R.string.messages_sent)) })

        fun hear(text: String) = AppBroadcasts.send(app, Intent(JS8EngineService.ACTION_DECODE).putExtra(JS8EngineService.EXTRA_TEXT, text))
        hear("W4QRP: N0CALL ACK")
        hear("KN4XYZ: W4QRP ACK")
        assertFalse(AppScreens.idleUntil(500) { ticks() != listOf(app.getString(R.string.messages_sent)) })
        hear("KN4XYZ: N0CALL ACK")
        assertTrue("two ticks: ${ticks()}", AppScreens.idleUntil(3_000) { ticks() == listOf(app.getString(R.string.messages_acked)) })
    }

    @Test fun theQueueChipOpensTheQueueAndAnUnsentBubbleCanBeCancelled() = thread { s, v ->
        v.findViewById<EditText>(R.id.compose_input).setText("waiting to go")
        v.findViewById<View>(R.id.send_button).performClick()
        waitQueued(1)
        val chip = v.findViewById<View>(R.id.queue_chip)
        assertEquals(View.VISIBLE, chip.visibility)
        chip.performClick()
        idle()
        // The bubble of the send that hasn't gone yet: tap it to cancel.
        val list = v.findViewById<RecyclerView>(R.id.messages_recycler_view)
        AppScreens.idleUntil(5_000) { (list.adapter?.itemCount ?: 0) > 0 }
        @Suppress("UNCHECKED_CAST")
        val a = list.adapter as RecyclerView.Adapter<RecyclerView.ViewHolder>
        val bubble = a.createViewHolder(FrameLayout(v.context), a.getItemViewType(0)).also { a.bindViewHolder(it, 0) }
            .itemView.findViewById<View>(R.id.bubble_container)
        bubble.performClick()
        idle()
        val popup: PopupMenu = ShadowPopupMenu.getLatestPopupMenu()
        assertTrue(popup.menu.findItem(R.id.action_cancel_send).isVisible)
        shadowOf(popup).onMenuItemClickListener.onMenuItemClick(popup.menu.findItem(R.id.action_cancel_send))
        AppScreens.idleUntil(3_000) { queued.isEmpty() }
        assertTrue(queued.isEmpty())
    }
}
