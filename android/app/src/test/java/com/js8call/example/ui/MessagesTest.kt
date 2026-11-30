package com.js8call.example.ui

import android.app.Application
import android.content.DialogInterface
import android.view.View
import android.widget.FrameLayout
import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModelProvider
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputLayout
import com.js8call.example.R
import com.js8call.example.data.MessageEntity
import com.js8call.example.data.MessageRepository
import com.js8call.example.testing.AppScreens
import com.js8call.example.testing.AppScreens.idle
import com.js8call.example.testing.ShadowMapLibre
import com.js8call.example.testing.ShadowMapView
import com.js8call.example.testing.ShadowOfflineManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The stored-message inbox: the repository, its view model and the Messages screen. */
@RunWith(RobolectricTestRunner::class)
@Config(
    instrumentedPackages = ["org.maplibre.android"],
    shadows = [ShadowMapLibre::class, ShadowMapView::class, ShadowOfflineManager::class]
)
class MessagesTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val repo get() = MessageRepository.getInstance(app)

    @Before fun setUp() {
        AppScreens.resetSingletons()
        PreferenceManager.getDefaultSharedPreferences(app).edit().putString("callsign", "N0CALL").putString("grid", "FN31").commit()
        runBlocking { repo.deleteAllMessages() }
    }

    /** The value of a Room LiveData once it has one. */
    private fun <T> LiveData<T>.await(done: (T) -> Boolean = { true }): T {
        var v: T? = null
        val o = androidx.lifecycle.Observer<T> { v = it }
        observeForever(o)
        AppScreens.idleUntil(5_000) { v?.let(done) == true }
        removeObserver(o)
        return v!!
    }

    @Test fun theRepositoryKeepsThreadsUnreadCountsAndStatus() = runBlocking {
        val inId = repo.insertIncomingMessage(" kn4xyz ", "kn4xyz", "HELLO", -9, 1500f)
        repo.insertIncomingMessage("@team", "w4qrp", "MEET AT 5", null, null, relayPath = "KX4ME")
        val outId = repo.insertOutgoingMessage("kn4xyz", "HI BACK")
        val convs = repo.getConversationsSync()
        assertTrue(convs.toString(), convs.any { it.callsign == "KN4XYZ" } && convs.any { it.callsign == "@TEAM" })
        assertEquals(2, repo.getTotalUnreadCountSync())
        assertEquals(listOf("HELLO", "HI BACK"), repo.getMessagesForConversationSync("KN4XYZ").map { it.text })
        assertEquals("W4QRP", repo.getMessagesForConversationSync("@TEAM").single().senderCallsign)

        repo.updateMessageStatus(outId, MessageEntity.STATUS_ACKED)
        assertEquals(MessageEntity.STATUS_ACKED, repo.getMessagesForConversationSync("KN4XYZ").last().status)
        repo.markMessageAsRead(inId)
        assertEquals(1, repo.getTotalUnreadCountSync())
        repo.markConversationAsRead("@TEAM")
        assertEquals(0, repo.getTotalUnreadCountSync())
        repo.insertIncomingMessage("W1AW", "W1AW", "QST", null, null)
        repo.markAllAsRead()
        assertEquals(0, repo.getTotalUnreadCountSync())

        val m = repo.getMessagesForConversationSync("W1AW").single()
        repo.updateMessage(m.copy(text = "QST QST"))
        assertEquals("QST QST", repo.getMessagesForConversationSync("W1AW").single().text)
        repo.deleteMessage(m.id)
        assertTrue(repo.getMessagesForConversationSync("W1AW").isEmpty())
        repo.deleteConversation("KN4XYZ")
        assertTrue(repo.getMessagesForConversationSync("KN4XYZ").isEmpty())
    }

    @Test fun liveListsFollowTheDatabase() {
        runBlocking { repo.insertIncomingMessage("KN4XYZ", "KN4XYZ", "ROAD BLOCKED AT BRIDGE", -9, 1500f) }
        assertEquals(1, repo.getAllMessages().await { it.isNotEmpty() }.size)
        assertEquals(1, repo.getTotalUnreadCount().await { it > 0 })
        assertEquals("ROAD BLOCKED AT BRIDGE", repo.searchMessages("%BRIDGE%").await { it.isNotEmpty() }.single().text)
    }

    @Test fun theViewModelWritesThrough() = AppScreens.withApp { s ->
        var vm: MessagesViewModel? = null
        s.onActivity { vm = ViewModelProvider(it)[MessagesViewModel::class.java] }
        val m = vm!!
        m.insertIncomingMessage("KN4XYZ", "KN4XYZ", "HELLO", snr = -5)
        m.getMessagesForConversation("KN4XYZ").await { it.isNotEmpty() }
        assertEquals("KN4XYZ", m.currentCallsign.value)
        assertEquals(1, m.totalUnreadCount.await { it > 0 })
        m.markConversationAsRead("KN4XYZ")
        assertEquals(0, m.totalUnreadCount.await { it == 0 })
        val id = runBlocking { repo.getMessagesForConversationSync("KN4XYZ").single().id }
        m.updateMessageStatus(id, MessageEntity.STATUS_FAILED)
        AppScreens.idleUntil(3_000) {
            runBlocking { repo.getMessagesForConversationSync("KN4XYZ").single().status } ==
                MessageEntity.STATUS_FAILED
        }
        assertEquals(1, m.searchMessages("%HELLO%").await { it.isNotEmpty() }.size)
        m.deleteMessage(id)
        AppScreens.idleUntil(3_000) { runBlocking { repo.getMessagesForConversationSync("KN4XYZ") }.isEmpty() }
        // Each write runs on its own coroutine: let one land before the next, or a delete can
        // finish before the insert it is meant to undo (a CI flake, 11-30).
        val landed = { call: String ->
            AppScreens.idleUntil(3_000) { runBlocking { repo.getMessagesForConversationSync(call) }.isNotEmpty() }
        }
        m.insertIncomingMessage("W1AW", "W1AW", "QST")
        landed("W1AW")
        m.deleteConversation("W1AW")
        AppScreens.idleUntil(3_000) { runBlocking { repo.getMessagesForConversationSync("W1AW") }.isEmpty() }
        m.insertIncomingMessage("K1ABC", "K1ABC", "CQ")
        landed("K1ABC")
        m.deleteAllMessages()
        assertTrue(m.conversations.await { it.isEmpty() }.isEmpty())
    }

    @Test fun theMessagesScreenOpensDeletesAndStartsThreads() = AppScreens.withApp { s ->
        runBlocking { repo.insertIncomingMessage("KN4XYZ", "KN4XYZ", "HELLO", -9, 1500f) }
        val v = AppScreens.open(s, R.id.navigation_messages).requireView()
        val list = v.findViewById<RecyclerView>(R.id.conversations_recycler_view)
        AppScreens.idleUntil(5_000) { (list.adapter?.itemCount ?: 0) > 0 }
        @Suppress("UNCHECKED_CAST")
        val a = list.adapter as RecyclerView.Adapter<RecyclerView.ViewHolder>
        val row = a.createViewHolder(FrameLayout(v.context), 0).also { a.bindViewHolder(it, 0) }.itemView
        row.performLongClick()
        idle()
        AppScreens.choose(AppScreens.dialog(), 0)
        AppScreens.press(AppScreens.dialog(), DialogInterface.BUTTON_POSITIVE)
        AppScreens.idleUntil(3_000) { runBlocking { repo.getConversationsSync() }.isEmpty() }
        assertTrue(runBlocking { repo.getConversationsSync() }.isEmpty())

        v.findViewById<View>(R.id.new_message_fab).performClick()
        idle()
        val d = AppScreens.dialog()
        val input = AppScreens.find<MaterialAutoCompleteTextView>(d.window!!.decorView).single()
        input.setText("N0CALL")
        d.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        assertNotNull("own callsign refused", AppScreens.find<TextInputLayout>(d.window!!.decorView).single().error)
        input.setText("NOT A CALL")
        d.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        assertNotNull(AppScreens.find<TextInputLayout>(d.window!!.decorView).single().error)
        input.setText("kn4xyz")
        assertNull("typing clears the error", AppScreens.find<TextInputLayout>(d.window!!.decorView).single().error)
        d.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idle()
        assertEquals(R.id.navigation_conversation, AppScreens.currentDestination(s))
    }
}
