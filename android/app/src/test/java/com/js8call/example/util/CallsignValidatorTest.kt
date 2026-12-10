package com.js8call.example.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallsignValidatorTest {
    @Test
    fun acceptsCommonAndPortableCallsigns() {
        assertTrue(CallsignValidator.isAmateurCallsign("K1ABC"))
        assertTrue(CallsignValidator.isAmateurCallsign("2W0OXE"))
        assertTrue(CallsignValidator.isAmateurCallsign("EA8/K1ABC"))
        assertTrue(CallsignValidator.isAmateurCallsign("K1ABC/P"))
    }

    @Test
    fun acceptsLetterDigitPrefixes() {
        assertTrue(CallsignValidator.isAmateurCallsign("A61AB"))
        assertTrue(CallsignValidator.isAmateurCallsign("E51ABC"))
        assertTrue(CallsignValidator.isAmateurCallsign("V73XX"))
        assertFalse(CallsignValidator.isAmateurCallsign("5NN"))
    }

    @Test
    fun rejectsCallsignLikeFreeText() {
        assertFalse(CallsignValidator.isAmateurCallsign("TEST123"))
        assertFalse(CallsignValidator.isAmateurCallsign("HELLO"))
        assertFalse(CallsignValidator.isAmateurCallsign("@ALLCALL"))
        assertFalse(CallsignValidator.isAmateurCallsign("K1ABC!"))
    }

    @Test
    fun acceptsGroupsIncludingSlashGroups() {
        assertTrue(CallsignValidator.isGroup("@ALLCALL"))
        assertTrue(CallsignValidator.isGroup("@DX/NA"))
        assertTrue(CallsignValidator.isGroup("@RESERVE/4"))
        assertTrue(CallsignValidator.isGroup("@QSOPARTY"))
        assertTrue(CallsignValidator.isGroup("@dx/eu"))
    }

    @Test
    fun rejectsMalformedGroups() {
        assertFalse(CallsignValidator.isGroup("@"))
        assertFalse(CallsignValidator.isGroup("@DX/"))
        assertFalse(CallsignValidator.isGroup("@/NA"))
        assertFalse(CallsignValidator.isGroup("@TOOLONGNAME"))
        assertFalse(CallsignValidator.isGroup("DX/NA"))
        assertFalse(CallsignValidator.isGroup("@DX NA"))
    }

    @Test
    fun sameStationNeedsTheWholeCallsign() {
        assertTrue(CallsignValidator.sameStation("q1abc/p", " Q1ABC/P "))
        assertFalse(CallsignValidator.sameStation("Q1ABC/P", "Q1ABC"))
        assertFalse(CallsignValidator.sameStation("Q1ABC/M", "Q1ABC/P"))
        assertFalse(CallsignValidator.sameStation("", ""))
    }

    @Test
    fun isMeFollowsDesktopJs8Call() {
        // Our full callsign.
        assertTrue(CallsignValidator.isMe("Q1ABC", "q1abc"))
        assertTrue(CallsignValidator.isMe("Q1ABC/P", "Q1ABC/P"))
        // A portable or prefixed station still answers to its base callsign.
        assertTrue(CallsignValidator.isMe("Q1ABC/P", "Q1ABC"))
        assertTrue(CallsignValidator.isMe("Q8/Q1ABC", "Q1ABC"))
        // The home station is not the portable one, and /P is not /M.
        assertFalse(CallsignValidator.isMe("Q1ABC", "Q1ABC/P"))
        assertFalse(CallsignValidator.isMe("Q1ABC/P", "Q1ABC/M"))
        assertFalse(CallsignValidator.isMe("Q1ABC", "Q2XYZ"))
        assertFalse(CallsignValidator.isMe("", "Q1ABC"))
        assertFalse(CallsignValidator.isMe("Q1ABC", ""))
    }

    @Test
    fun baseIsTheLongestPart() {
        assertEquals("Q1ABC", CallsignValidator.base("q1abc/p"))
        assertEquals("Q1ABC", CallsignValidator.base("Q8/Q1ABC/P"))
        assertEquals("Q1ABC", CallsignValidator.base("Q1ABC"))
    }
}
