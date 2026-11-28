package com.js8call.example.storeforward

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeldBookTest {
    private val day = 24 * 3600_000L
    private val t0 = 1_764_000_000_000L

    private fun relay(to: String = "N0CALL", from: String = "K1ABC", text: String = "HELLO", at: Long = t0) =
        Held(0, to, from, text, at, Held.Kind.RELAY)

    private fun post(at: Long = t0, expires: Long? = null, report: String? = null) =
        Held(0, "@TEAM", "N0CALL", "SITREP", at, Held.Kind.POSTED, expiresMs = expires, reportId = report)

    @Test fun idsAreNeverReused() {
        val book = HeldBook(held = listOf(relay().copy(id = 41)), nextId = 3)
        assertEquals(42, book.nextId) // past the highest id held, whatever the file said
        val a = book.add(relay(text = "A"), t0)
        val b = book.add(relay(text = "B"), t0)
        assertEquals(listOf(41, 42, 43), book.held.map { it.id })
        book.delete(a.id)
        assertEquals(44, book.add(relay(text = "C"), t0).id)
        assertEquals(b, book.held.first { it.id == 43 })
    }

    @Test fun relaysGiveWayOldestFirstButPostsNever() {
        val book = HeldBook()
        val posted = book.add(post(at = t0 - 10 * day), t0)
        repeat(Held.MAX_RELAY_HOLDS) { book.add(relay(text = "M$it", at = t0 + it), t0 + it) }
        assertEquals(Held.MAX_RELAY_HOLDS, book.held.count { it.kind == Held.Kind.RELAY })
        book.add(relay(text = "NEW", at = t0 + 1_000), t0 + 1_000)
        val relays = book.held.filter { it.kind == Held.Kind.RELAY }
        assertEquals(Held.MAX_RELAY_HOLDS, relays.size)
        assertFalse(relays.any { it.text == "M0" })
        assertTrue(relays.any { it.text == "NEW" })
        assertTrue(posted in book.held)
    }

    @Test fun addingARelayDropsExpiredOnes() {
        val book = HeldBook()
        book.add(relay(text = "OLD", at = t0), t0)
        book.add(relay(text = "NEW", at = t0 + 31 * day), t0 + 31 * day)
        assertEquals(listOf("NEW"), book.held.map { it.text })
    }

    @Test fun markSentRecordsTheBaseCallsign() {
        val book = HeldBook()
        val h = book.add(relay(), t0)
        book.markSent(h.id, "w2/n0call/p", t0 + 5)
        val sent = book.held.single()
        assertEquals(setOf("N0CALL"), sent.deliveredTo)
        assertEquals(1, sent.sends)
        assertEquals(t0 + 5, sent.lastSentMs)
        assertTrue(sent.delivered)
    }

    @Test fun updateAndPostedFor() {
        val book = HeldBook()
        val p = book.add(post(report = "r1"), t0)
        assertEquals(p, book.postedFor("r1"))
        assertNull(book.postedFor("r2"))
        book.update(p.copy(text = "UPDATED"))
        assertEquals("UPDATED", book.postedFor("r1")!!.text)
    }

    @Test fun duplicateIgnoresCaseOfCallsButNotText() {
        val book = HeldBook()
        book.add(relay(to = "N0CALL", from = "K1ABC", text = "HELLO"), t0)
        assertTrue(book.duplicate("n0call", "k1abc", "HELLO"))
        assertFalse(book.duplicate("N0CALL", "K1ABC", "hello"))
        assertFalse(book.duplicate("W1AW", "K1ABC", "HELLO"))
    }

    @Test fun pruneDropsExpiredPostsAndStaleOffers() {
        val book = HeldBook()
        book.add(post(expires = t0 + day), t0)
        book.addWaiting("K1ABC", 7, t0)
        assertFalse(book.prune(t0 + day)) // expired, but kept a day for the list
        assertTrue(book.prune(t0 + 2 * day + 1))
        assertTrue(book.held.isEmpty())
        assertEquals(1, book.waiting.size) // the offer lasts 3 days
        assertTrue(book.prune(t0 + 3 * day))
        assertTrue(book.waiting.isEmpty())
        assertFalse(book.prune(t0 + 4 * day)) // nothing left to drop
    }

    @Test fun offersAreDeduplicatedByBaseCallAndCapped() {
        val book = HeldBook()
        book.addWaiting("K1ABC", 1, t0)
        book.addWaiting("K1ABC/P", 1, t0 + 9)
        assertEquals(1, book.waiting.size)
        assertEquals(t0 + 9, book.waiting.single().seenMs)
        repeat(HeldBook.MAX_WAITING + 20) { book.addWaiting("W${it}AW", it, t0 + 100 + it) }
        assertEquals(HeldBook.MAX_WAITING, book.waiting.size)
        assertFalse(book.waiting.any { it.station == "K1ABC" }) // the oldest offer went
    }

    @Test fun gotFromClearsOnlyOffersWeAskedFor() {
        val book = HeldBook()
        book.addWaiting("K1ABC", 1, t0)
        book.addWaiting("K1ABC", 2, t0)
        assertFalse(book.gotFrom("K1ABC", null)) // not asked yet
        book.markAsked("K1ABC", 1, t0 + 1)
        assertTrue(book.gotFrom("K1ABC/P", null))
        assertEquals(listOf(2), book.waiting.map { it.id })
        book.dismissWaiting("K1ABC", 2)
        assertTrue(book.waiting.isEmpty())
    }
}
