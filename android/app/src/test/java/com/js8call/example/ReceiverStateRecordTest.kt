package com.js8call.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiverStateRecordTest {
    @Test fun everyStateComesBackAsItWasLeft() {
        for (state in ReceiverStateRecord.State.values()) {
            assertEquals(
                ReceiverStateRecord.Snapshot(state, 1_764_352_365_000L),
                ReceiverStateRecord.decode(ReceiverStateRecord.encode(state, 1_764_352_365_000L))
            )
        }
    }

    @Test fun theRecordFitsWellInsideAndroidsLimit() {
        // Android keeps at most 128 bytes of process state.
        ReceiverStateRecord.State.values().forEach { assertTrue(ReceiverStateRecord.encode(it, Long.MAX_VALUE).size <= 64) }
    }

    @Test fun noRecordOrAnUnknownOneIsNotRead() {
        assertNull(ReceiverStateRecord.decode(null))
        assertNull(ReceiverStateRecord.decode(ByteArray(0)))
        assertNull(ReceiverStateRecord.decode("rx1|sideways|5".toByteArray()))
        assertNull(ReceiverStateRecord.decode("rx2|on|5".toByteArray()))
        assertNull(ReceiverStateRecord.decode("rx1|on|soon".toByteArray()))
        assertNull(ReceiverStateRecord.decode(ByteArray(200) { 'x'.code.toByte() }))
    }
}
