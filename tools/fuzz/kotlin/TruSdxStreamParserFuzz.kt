package com.js8call.example.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.js8call.example.service.TruSdxStreamParser

/**
 * The (tr)uSDX serial stream: CAT replies and 8-bit audio from the radio's USB port, split into
 * reads of any size. Garbage on the wire is expected (a loose cable, a reset radio).
 *
 * Checks: nothing throws; every byte fed is counted; held bytes stay under the frame cap; audio
 * never contains ';'; every CAT reply ends in exactly one ';'; audio plus CAT bytes never exceed
 * what was fed; and the same bytes give the same output however they are split into reads.
 */
object TruSdxStreamParserFuzz {
    private class Rec : TruSdxStreamParser.Sink {
        val out = StringBuilder()
        var audio = 0L
        override fun onCatMessage(message: String) {
            check(message.endsWith(";") && message.indexOf(';') == message.length - 1) { "CAT reply framing" }
            out.append("C:").append(message)
        }
        override fun onAudioFrame(samplesU8: ByteArray) {
            check(samplesU8.isNotEmpty()) { "empty audio frame" }
            check(samplesU8.none { it == ';'.code.toByte() }) { "';' leaked into audio" }
            audio += samplesU8.size
            out.append("A:").append(samplesU8.size)
        }
        override fun onResync(reason: String) {
            out.append("R")
        }
    }

    @JvmStatic
    fun fuzzerTestOneInput(d: FuzzedDataProvider) {
        val chunkSeed = d.consumeInt(1, 4096)
        val bytes = d.consumeRemainingAsBytes()
        if (bytes.size > TruSdxStreamParser.MAX_FRAME_BYTES / 2) return // keep the split check exact

        val whole = Rec()
        val a = TruSdxStreamParser(whole)
        a.feed(bytes)
        check(a.totalBytes == bytes.size.toLong()) { "byte count" }
        check(a.pendingBytes <= TruSdxStreamParser.MAX_FRAME_BYTES) { "pending cap" }
        check(a.audioBytes + a.catBytes <= a.totalBytes) { "more out than in" }
        check(a.resyncs == 0L) { "resync on a short input" }

        // Same bytes in uneven reads: audio batching may differ, the CAT replies and total audio must not.
        val split = Rec()
        val b = TruSdxStreamParser(split)
        var i = 0
        var step = chunkSeed
        while (i < bytes.size) {
            val n = minOf(1 + Math.floorMod(step, 97), bytes.size - i)
            b.feed(bytes.copyOfRange(i, i + n))
            i += n
            step = step * 31 + 7
        }
        check(b.totalBytes == a.totalBytes) { "split byte count" }
        val catWhole = Regex("C:[^;]*;").findAll(whole.out).map { it.value }.toList()
        val catSplit = Regex("C:[^;]*;").findAll(split.out).map { it.value }.toList()
        check(catWhole == catSplit) { "CAT replies depend on read boundaries" }
        check(a.audioBytes == b.audioBytes) { "audio count depends on read boundaries" }
        check(a.streaming == b.streaming) { "stream state depends on read boundaries" }
    }
}
