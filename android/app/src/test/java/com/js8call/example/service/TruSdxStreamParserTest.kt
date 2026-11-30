package com.js8call.example.service

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TruSdxStreamParserTest {
    private class Rec : TruSdxStreamParser.Sink {
        val cat = mutableListOf<String>()
        val audio = mutableListOf<ByteArray>()
        val resyncs = mutableListOf<String>()
        override fun onCatMessage(message: String) {
            cat += message
        }
        override fun onAudioFrame(samplesU8: ByteArray) {
            audio += samplesU8
        }
        override fun onResync(reason: String) {
            resyncs += reason
        }
        fun audioBytes() = audio.fold(ByteArray(0)) { a, b -> a + b }
    }

    private fun ascii(s: String) = s.toByteArray(Charsets.US_ASCII)

    @Test fun catRepliesWholeOrSplit() {
        val r = Rec()
        val p = TruSdxStreamParser(r)
        p.feed(ascii("FA00007078000;I"))
        p.feed(ascii("F00007078000000;"))
        assertEquals(listOf("FA00007078000;", "IF00007078000000;"), r.cat)
        assertEquals(0, p.pendingBytes)
        assertEquals(2L, p.catMessages)
    }

    @Test fun audioAfterUsUntilSemicolon() {
        val r = Rec()
        val p = TruSdxStreamParser(r)
        val samples = ByteArray(10) { (100 + it).toByte() }
        p.feed(ascii("US") + samples)
        assertTrue(p.streaming)
        assertTrue(r.audio.isEmpty()) // below the flush size, still buffered
        p.feed(ascii(";FA00007078000;"))
        assertFalse(p.streaming)
        assertArrayEquals(samples, r.audioBytes())
        assertEquals(listOf("FA00007078000;"), r.cat)
    }

    @Test fun usInsideOneChunkWithCatBefore() {
        val r = Rec()
        val p = TruSdxStreamParser(r)
        val samples = ByteArray(300) { 0x40 }
        p.feed(ascii("ID020;US") + samples + ascii(";"))
        assertEquals(listOf("ID020;"), r.cat)
        assertArrayEquals(samples, r.audioBytes())
        assertEquals(300L, p.audioBytes)
    }

    @Test fun shortStreamInOneReadDoesNotSwallowTheNextReply() {
        // The stream ends at its ';' even when "US", the audio and the ';' arrive together.
        val r = Rec()
        val p = TruSdxStreamParser(r)
        p.feed(ascii("US") + ByteArray(20) { 0x50 } + ascii(";FA00007078000;"))
        assertFalse(p.streaming)
        assertEquals(20, r.audioBytes().size)
        assertEquals(listOf("FA00007078000;"), r.cat)
    }

    @Test fun audioIsHeldUntilABatchIsReady() {
        val r = Rec()
        val p = TruSdxStreamParser(r)
        p.feed(ascii("US") + ByteArray(100) { 1 })
        p.feed(ByteArray(100) { 1 })
        assertTrue(r.audio.isEmpty()) // 200 held, below the batch size
        p.feed(ByteArray(100) { 1 })
        assertEquals(listOf(300), r.audio.map { it.size }) // everything held goes out together
        p.feed(ByteArray(50) { 1 } + ascii(";"))
        assertEquals(listOf(300, 50), r.audio.map { it.size }) // ';' flushes the rest
    }

    @Test fun runawayReplyIsDropped() {
        val r = Rec()
        val p = TruSdxStreamParser(r)
        p.feed(ByteArray(TruSdxStreamParser.MAX_FRAME_BYTES) { 'A'.code.toByte() })
        p.feed(ascii("B"))
        assertEquals(listOf("frame-overflow"), r.resyncs)
        p.feed(ascii("FA1;"))
        assertEquals(listOf("BFA1;"), r.cat)
    }

    @Test fun emptySegmentsAndLengthLimits() {
        val r = Rec()
        val p = TruSdxStreamParser(r)
        p.feed(ascii(";;;"))
        p.feed(ascii("FA1;"), 0)
        p.feed(ascii("FA1;"), 99) // longer than the buffer: clamped
        assertEquals(listOf("FA1;"), r.cat)
        p.reset()
        assertEquals(0L, p.totalBytes)
        assertFalse(p.streaming)
    }
}
