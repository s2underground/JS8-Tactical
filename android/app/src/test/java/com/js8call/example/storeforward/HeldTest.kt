package com.js8call.example.storeforward

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeldTest {
    private val now = 1_000_000_000L
    private fun relay(
        id: Int,
        to: String,
        from: String = "W1AW",
        text: String = "HELLO",
        at: Long = now - 1000,
        delivered: Set<String> = emptySet()
    ) = Held(id, to, from, text, at, Held.Kind.RELAY, deliveredTo = delivered)
    private fun posted(id: Int, to: String, expires: Long? = null, delivered: Set<String> = emptySet()) =
        Held(id, to, "KX4ME", "SITREP ALL QUIET", now - 1000, Held.Kind.POSTED, expiresMs = expires, deliveredTo = delivered)

    @Test fun baseCallsign() {
        assertEquals("W9NWS", Held.base("W9NWS/P"))
        assertEquals("W9NWS", Held.base("VE3/W9NWS"))
        assertEquals("@GHOSTNET", Held.base("@ghostnet"))
    }

    @Test fun queryMsgsDirectedAnswersYesOrNo() {
        val all = listOf(relay(5, "W9NWS"), relay(6, "K2ABC"))
        assertEquals("W9NWS YES MSG ID 5", HeldLogic.answerQueryMsgs(all, "W9NWS", "KX4ME", toMe = true, now = now))
        assertEquals("KD8ABC NO", HeldLogic.answerQueryMsgs(all, "KD8ABC", "KX4ME", toMe = true, now = now))
        // To @ALLCALL with nothing: stay quiet (desktop only answers NO when asked directly).
        assertNull(HeldLogic.answerQueryMsgs(all, "KD8ABC", "@ALLCALL", toMe = false, now = now))
        assertEquals("W9NWS/P YES MSG ID 5", HeldLogic.answerQueryMsgs(all, "W9NWS/P", "@ALLCALL", toMe = false, now = now))
    }

    @Test fun deliveredIndividualMessagesAreNotOfferedAgainButCanBeRefetched() {
        val all = listOf(relay(5, "W9NWS", delivered = setOf("W9NWS")))
        assertEquals("W9NWS NO", HeldLogic.answerQueryMsgs(all, "W9NWS", "KX4ME", toMe = true, now = now))
        assertEquals("W9NWS MSG HELLO FROM W1AW", HeldLogic.answerQueryMsg(all, 5, "W9NWS", now)?.first)
        // Someone else can't fetch it.
        assertNull(HeldLogic.answerQueryMsg(all, 5, "K2ABC", now))
    }

    @Test fun groupPostsGoToAnyoneOnceEach() {
        val all = listOf(posted(7, "@GHOSTNET", delivered = setOf("K2ABC")))
        assertEquals("W9NWS YES MSG ID 7", HeldLogic.answerQueryMsgs(all, "W9NWS", "@GHOSTNET", toMe = false, now = now))
        assertNull(HeldLogic.answerQueryMsgs(all, "K2ABC", "@GHOSTNET", toMe = false, now = now))
        // Asking this station directly also finds group posts.
        assertEquals("W9NWS YES MSG ID 7", HeldLogic.answerQueryMsgs(all, "W9NWS", "KX4ME", toMe = true, now = now))
        assertEquals("W9NWS MSG SITREP ALL QUIET FROM KX4ME", HeldLogic.answerQueryMsg(all, 7, "W9NWS", now)?.first)
    }

    @Test fun expiryAndTheDesktopGroupWindow() {
        val all =
            listOf(
                posted(1, "@GHOSTNET", expires = now - 1),
                relay(2, "@GHOSTNET", at = now - Held.GROUP_FLOOR_MS - 1),
                relay(3, "@GHOSTNET")
            )
        assertEquals("W9NWS YES MSG ID 3", HeldLogic.answerQueryMsgs(all, "W9NWS", "@GHOSTNET", toMe = false, now = now))
        assertNull(HeldLogic.answerQueryMsg(all, 1, "W9NWS", now))
    }

    @Test fun nextMsgIdLooksAhead() {
        val all = listOf(relay(5, "W9NWS", text = "ONE"), relay(9, "W9NWS", text = "TWO"))
        assertEquals("W9NWS MSG ONE FROM W1AW NEXT MSG ID 9", HeldLogic.answerQueryMsg(all, 5, "W9NWS", now)?.first)
        assertEquals("W9NWS MSG TWO FROM W1AW", HeldLogic.answerQueryMsg(all, 9, "W9NWS", now)?.first)
    }

    @Test fun heartbeatAckMentionsWaitingMessage() {
        val all = listOf(relay(5, "W9NWS"), posted(7, "@GHOSTNET"))
        assertEquals(" MSG ID 5", HeldLogic.heartbeatExtra(all, "W9NWS", "@HB", now))
        // Group posts aren't pushed on every @HB heartbeat (as desktop).
        assertEquals("", HeldLogic.heartbeatExtra(all, "K2ABC", "@HB", now))
    }

    @Test fun parsing() {
        assertEquals(SfParse.Offer("W9NWS", 5), SfParse.offer("W9NWS: KX4ME YES MSG ID 5", "KX4ME"))
        assertEquals(SfParse.Offer("W9NWS", 12), SfParse.offer("W9NWS: KX4ME HEARTBEAT SNR -10 MSG ID 12", "KX4ME"))
        assertNull(SfParse.offer("W9NWS: K2ABC YES MSG ID 5", "KX4ME"))
        // A portable station hears offers to its home callsign; the home station not those to /P.
        assertEquals(SfParse.Offer("Q2XYZ", 7), SfParse.offer("Q2XYZ: Q1ABC YES MSG ID 7", "Q1ABC/P"))
        assertNull(SfParse.offer("Q2XYZ: Q1ABC/P YES MSG ID 7", "Q1ABC"))
        assertEquals(5, SfParse.offerTail("MSG ID 5 "))
        assertEquals("W9NWS" to "MEET AT 1800", SfParse.msgTo("W9NWS MEET AT 1800"))
        assertNull(SfParse.msgTo("W9NWS"))
        assertEquals(42, SfParse.queryMsgId("MSG 42"))
        val d = SfParse.delivered("MEET AT 1800 FROM W1AW NEXT MSG ID 9")
        assertEquals("MEET AT 1800", d.text)
        assertEquals("W1AW", d.author)
        assertEquals(9, d.next)
        assertNull(SfParse.delivered("GREETINGS FROM HOME").author)
    }

    @Test fun deliveredFlag() {
        assertTrue(relay(1, "W9NWS", delivered = setOf("W9NWS/P")).delivered)
        assertFalse(relay(1, "@GHOSTNET", delivered = setOf("W9NWS")).delivered)
    }

    // --- Keeping the held list bounded (audit L9)

    private fun relay(id: Int, to: String, receivedMs: Long, delivered: Boolean = false, lastSentMs: Long? = null) = Held(
        id = id,
        to = to,
        from = "W1ABC",
        text = "T$id",
        receivedMs = receivedMs,
        kind = Held.Kind.RELAY,
        deliveredTo = if (delivered) setOf(to) else emptySet(),
        lastSentMs = lastSentMs
    )

    @Test
    fun relayedMessagesForOneStationAreNotKeptForever() {
        val day = 24 * 3600_000L
        val now = 100 * day
        assertTrue(Held.kept(relay(1, "K2XYZ", now - 29 * day), now))
        assertFalse(Held.kept(relay(2, "K2XYZ", now - 31 * day), now))
        assertTrue(Held.kept(relay(3, "K2XYZ", now - 20 * day, delivered = true, lastSentMs = now - 6 * day), now))
        assertFalse(Held.kept(relay(4, "K2XYZ", now - 20 * day, delivered = true, lastSentMs = now - 8 * day), now))
        // Group messages keep their own window; the operator's posts aren't touched.
        assertFalse(Held.kept(relay(5, "@RACES", now - 4 * day), now))
        val post = Held(id = 6, to = "@RACES", from = "KN4CRD", text = "P", receivedMs = 0, kind = Held.Kind.POSTED)
        assertTrue(Held.kept(post, now))
    }

    @Test
    fun theOldestRelayedHoldsGiveWayPastTheCeiling() {
        val post = Held(id = 99, to = "@RACES", from = "KN4CRD", text = "P", receivedMs = 0, kind = Held.Kind.POSTED)
        val held = (1..5).map { relay(it, "K2XYZ", it * 1000L) } + post
        val room = Held.makeRoomForRelay(held, max = 3)
        assertEquals(listOf(4, 5, 99), room.map { it.id })
        assertEquals(held, Held.makeRoomForRelay(held, max = 10))
    }
}
