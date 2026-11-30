package com.js8call.example.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PskSpotQueueTest {
    private fun PskSpotQueue.hear(call: String, f: Long, now: Long, snr: Int = 0) =
        add(call, "fn31", snr, f, "js8", now, now)

    @Test fun heardAgainOnTheSameBandReplacesTheWaitingSpot() {
        val q = PskSpotQueue()
        q.hear("k1abc", 14_078_000, 1_000, snr = -10)
        q.hear(" K1ABC ", 14_079_000, 1_100, snr = 3)
        assertEquals(1, q.size)
        val s = q.pop()!!
        assertEquals("K1ABC", s.call)
        assertEquals("FN31", s.grid)
        assertEquals("JS8", s.mode)
        assertEquals(3, s.snr)
        assertEquals(14_079_000, s.frequencyHz)
    }

    @Test fun anotherBandIsAnotherSpot() {
        val q = PskSpotQueue()
        q.hear("K1ABC", 14_078_000, 1_000)
        q.hear("K1ABC", 7_078_000, 1_000)
        assertEquals(2, q.size)
    }

    @Test fun sentStationIsNotQueuedAgainWithinTheHour() {
        val q = PskSpotQueue(cacheTimeoutSeconds = 3600)
        q.hear("K1ABC", 14_078_000, 1_000)
        q.pop()
        q.hear("K1ABC", 14_078_000, 2_000)
        assertTrue(q.isEmpty())
        q.hear("K1ABC", 14_078_000, 1_000 + 3601)
        assertEquals(1, q.size)
    }

    @Test fun blankCallsAreIgnored() {
        val q = PskSpotQueue()
        q.hear("   ", 14_078_000, 1_000)
        assertTrue(q.isEmpty())
        assertNull(q.peek())
    }

    @Test fun takenSpotsGoBackInOrder() {
        val q = PskSpotQueue()
        listOf("A1A", "B1B", "C1C").forEach { q.hear(it, 14_078_000, 1_000) }
        val taken = listOf(q.pop()!!, q.pop()!!)
        q.pushFront(taken)
        assertEquals(listOf("A1A", "B1B", "C1C"), List(3) { q.pop()!!.call })
    }

    @Test fun clearForgetsTheHour() {
        val q = PskSpotQueue()
        q.hear("K1ABC", 14_078_000, 1_000)
        q.clear()
        q.hear("K1ABC", 14_078_000, 1_001)
        assertEquals(1, q.size)
    }
}
