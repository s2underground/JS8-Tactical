package com.js8call.example.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AckMatcherTest {
    private val acks = AckMatcher(windowMs = 1_000)
    private fun sent(id: Long, text: String, now: Long = 0, directed: String? = null) = acks.sent(id, text, directed, now)
    private fun heard(frame: String, now: Long = 1, me: String = "Q1ABC") = acks.heard(frame, me, now)

    @Test fun anAckFromTheStationMarksItsMessageOnce() {
        sent(7, "Q2XYZ MSG MEET AT 5")
        assertEquals(7L, heard("Q2XYZ: Q1ABC ACK"))
        assertNull("used up", heard("Q2XYZ: Q1ABC ACK"))
    }

    @Test fun stationsThatDifferOnlyInSuffixAreToldApart() {
        sent(1, "Q1ABC/P MSG TO THE PORTABLE")
        sent(2, "Q1ABC/2 MSG TO THE HOME STATION")
        assertEquals(1L, heard("Q1ABC/P: Q1ABC ACK"))
        assertNull(heard("Q1ABC/M: Q1ABC ACK"))
        assertEquals(2L, heard("Q1ABC/2: Q1ABC ACK"))
    }

    @Test fun aPortableAnsweringToItsHomeCallCounts() {
        sent(1, "Q2XYZ MSG HELLO")
        assertEquals(1L, heard("Q2XYZ/P: Q1ABC ACK"))
        // The other way round it is another station.
        sent(2, "Q2XYZ/P MSG HELLO")
        assertNull(heard("Q2XYZ: Q1ABC ACK"))
    }

    @Test fun theNewestUnacknowledgedMessageIsTheOneAnswered() {
        sent(1, "Q2XYZ MSG FIRST")
        sent(2, "Q2XYZ MSG SECOND")
        assertEquals(2L, heard("Q2XYZ: Q1ABC ACK"))
        assertEquals(1L, heard("Q2XYZ: Q1ABC ACK"))
    }

    @Test fun acksForSomeoneElseOrAboutSomethingElseAreLeftAlone() {
        sent(1, "Q2XYZ MSG HELLO")
        assertNull("to another station", heard("Q2XYZ: Q3DEF ACK"))
        assertNull("from another station", heard("Q3DEF: Q1ABC ACK"))
        assertNull("an old-style heartbeat answer", heard("Q2XYZ: Q1ABC ACK -12"))
        assertNull("not an ACK", heard("Q2XYZ: Q1ABC NACK"))
        assertNull("only mentions it", heard("Q2XYZ: Q1ABC PLEASE ACK"))
        assertEquals(1L, heard("Q2XYZ: Q1ABC ACK \u2662"))
    }

    @Test fun aLateAckIsNotMatched() {
        sent(1, "Q2XYZ MSG HELLO")
        assertNull(heard("Q2XYZ: Q1ABC ACK", now = 1_001))
    }

    @Test fun onlyStoredMessagesToOneStationWaitForAnAck() {
        assertEquals("Q2XYZ", AckMatcher.storedFor("Q2XYZ MSG HELLO", "Q2XYZ"))
        assertEquals("Q2XYZ", AckMatcher.storedFor("MSG HELLO", "Q2XYZ"))
        assertEquals("the holder acknowledges", "Q2XYZ", AckMatcher.storedFor("Q2XYZ MSG TO:Q3DEF HELLO", "Q2XYZ"))
        assertNull(AckMatcher.storedFor("Q2XYZ HELLO", "Q2XYZ"))
        assertNull(AckMatcher.storedFor("Q2XYZ SNR?", "Q2XYZ"))
        assertNull(AckMatcher.storedFor("@TEAM MSG HELLO", "@TEAM"))
        assertNull(AckMatcher.storedFor("MSG HELLO", null))
    }
}
