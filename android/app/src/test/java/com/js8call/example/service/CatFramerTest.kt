package com.js8call.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CatFramerTest {
    private fun b(s: String) = s.toByteArray(Charsets.US_ASCII)

    @Test fun splitsAndJoinsAcrossChunks() {
        val f = CatFramer()
        assertEquals(listOf("ID", "FA0000707"), f.feed(b("ID;FA0000707;OM")).take(2))
        assertEquals(2, f.pending)
        assertEquals(listOf("OM0000"), f.feed(b("0000;")))
        assertEquals(0, f.pending)
    }

    @Test fun runawayInputIsDropped() {
        val f = CatFramer(maxPending = 16)
        assertEquals(emptyList<String>(), f.feed(ByteArray(17) { 'X'.code.toByte() }))
        assertEquals(0, f.pending)
        assertEquals(listOf("FA1"), f.feed(b("FA1;")))
    }

    @Test fun nonAsciiBytesDoNotBreakFraming() {
        val f = CatFramer()
        val out = f.feed(byteArrayOf(0xFF.toByte(), 0x80.toByte()) + b(";FA7078000;"))
        assertEquals(2, out.size)
        assertEquals("FA7078000", out[1])
    }

    @Test fun frequency() {
        assertEquals(7_078_000L, CatFramer.frequencyHz("FA00007078000"))
        assertNull(CatFramer.frequencyHz("FA"))
        assertNull(CatFramer.frequencyHz("FAxyz"))
        assertNull(CatFramer.frequencyHz("FA-5"))
        assertNull(CatFramer.frequencyHz("FA0"))
        assertNull(CatFramer.frequencyHz("IF00007078000"))
    }
}
