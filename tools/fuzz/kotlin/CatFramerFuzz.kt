package com.js8call.example.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.js8call.example.service.CatFramer

/**
 * QMX (Kenwood-style) CAT replies from the radio's USB serial port, in reads of any size.
 *
 * Checks: nothing throws; no message contains ';'; held characters never pass the cap; while the
 * cap isn't reached, the same bytes give the same messages however they are split into reads; a
 * frequency read from an "FA" reply is always positive.
 */
object CatFramerFuzz {
    @JvmStatic
    fun fuzzerTestOneInput(d: FuzzedDataProvider) {
        val cap = d.consumeInt(1, 256)
        val seed = d.consumeInt()
        val bytes = d.consumeRemainingAsBytes()

        val whole = CatFramer(cap)
        val a = whole.feed(bytes)
        check(whole.pending <= cap) { "pending cap" }

        val split = CatFramer(cap)
        val b = ArrayList<String>()
        var capHit = false
        var i = 0
        var step = seed
        while (i < bytes.size) {
            val n = minOf(1 + Math.floorMod(step, 31), bytes.size - i)
            val before = split.pending
            b += split.feed(bytes.copyOfRange(i, i + n))
            if (before + n > cap) capHit = true
            check(split.pending <= cap) { "pending cap (split)" }
            i += n
            step = step * 1103515245 + 12345
        }
        for (m in a + b) {
            check(';' !in m) { "';' inside a message" }
            CatFramer.frequencyHz(m)?.let { check(it > 0) { "non-positive frequency" } }
        }
        if (!capHit && bytes.size <= cap) check(a == b) { "messages depend on read boundaries" }
    }
}
