package com.js8call.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RigPortHintTest {
    @Test fun aSinglePortDeviceAddsNothing() {
        assertNull(RigPortHint.noAnswer(chosen = 0, portsOnChip = 1, answeredBefore = null))
        assertNull(RigPortHint.noAnswer(chosen = 0, portsOnChip = 0, answeredBefore = 1))
    }

    @Test fun namesThePortTheRadioAnsweredOnBefore() {
        // A Xiegu X6200 shows two ports and answers CAT on port 1; port 0 was picked by hand.
        val hint = RigPortHint.noAnswer(chosen = 0, portsOnChip = 2, answeredBefore = 1)!!
        assertTrue(hint, "didn't answer on port 0" in hint)
        assertTrue(hint, "pick port 1, or Auto" in hint)
    }

    @Test fun withoutAnEarlierAnswerSuggestsTheOthersOrAuto() {
        val hint = RigPortHint.noAnswer(chosen = 1, portsOnChip = 2, answeredBefore = null)!!
        assertTrue(hint, "try another, or Auto" in hint)
        // The same port having answered before (radio off now) gives no wrong pointer either.
        assertEquals(hint, RigPortHint.noAnswer(chosen = 1, portsOnChip = 2, answeredBefore = 1))
    }
}
