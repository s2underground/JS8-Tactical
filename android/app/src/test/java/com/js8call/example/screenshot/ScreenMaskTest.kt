package com.js8call.example.screenshot

import com.js8call.example.util.CallsignValidator
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenMaskTest {
    private val mask = ScreenMask(ByteArray(32) { it.toByte() })

    @Test fun textWithoutCallsignsIsLeftAlone() {
        for (text in listOf("", "@GHOSTNET SNR -12", "HB 1500 Hz", "Speed: Normal", "JS8CALL JS8A A2DP", "8N1 at 9600", "v1.2.0-alpha.8")) {
            assertNull(text, mask.mask(text))
        }
    }

    @Test fun callsignsBecomeQCallsOfTheSameLength() {
        for (call in listOf("K1A", "Q1AB", "Q1ABC", "Q1ABCD", "QAB1CDE", "QAB1CDEF")) {
            assertTrue(call, CallsignValidator.isBaseCallsign(call))
            val alias = mask.alias(call)
            assertEquals(call, call.length, alias.length)
            assertTrue("$call -> $alias", CallsignValidator.isBaseCallsign(alias))
            assertTrue("$call -> $alias", alias.startsWith("Q"))
            assertNotEquals(call, alias)
        }
    }

    @Test fun theSameStationAlwaysGetsTheSameAlias() {
        val first = mask.maskString("Q1ABC: @GHOSTNET Q2XYZ SNR -10")
        assertEquals(first, mask.maskString("Q1ABC: @GHOSTNET Q2XYZ SNR -10"))
        // A new mask with the same key (the app restarted) gives the same aliases.
        assertEquals(first, ScreenMask(ByteArray(32) { it.toByte() }).maskString("Q1ABC: @GHOSTNET Q2XYZ SNR -10"))
        val alias = mask.alias("Q1ABC")
        assertEquals("$alias: @GHOSTNET ${mask.alias("Q2XYZ")} SNR -10", first)
    }

    @Test fun anotherKeyGivesOtherAliases() {
        val other = ScreenMask(ByteArray(32) { (it + 1).toByte() })
        assertNotEquals(mask.alias("Q1ABC"), other.alias("Q1ABC"))
    }

    @Test fun differentStationsNeverShareAnAlias() {
        val calls = (0 until 2000).map {
            "Q${it % 10}" + "ABCDEFGHIJ"[it / 10 % 10] + "KLMNOPQRST"[it / 100 % 10] + "UVWXY"[it / 1000 % 5]
        }.distinct()
        val aliases = calls.map { mask.alias(it) }
        assertEquals(calls.size, aliases.toSet().size)
    }

    @Test fun prefixesAndSuffixesAreKept() {
        val alias = mask.alias("Q1ABC")
        assertEquals("$alias/P", mask.maskString("Q1ABC/P"))
        assertEquals("<$alias/M>", mask.maskString("<Q1ABC/M>"))
    }

    @Test fun gridsAreHidden() {
        assertEquals("GRID XX00", mask.maskString("GRID FN31"))
        assertEquals("XX00XX at XX00xx", mask.maskString("FN31PR at FN31pr"))
        assertEquals("XX00XX00", mask.maskString("FN31PR12"))
    }

    @Test fun positionsInReportsAreHidden() {
        assertEquals("LOCATION 00X XX 00 00 NOW", mask.maskString("LOCATION 16S FD 64 32 NOW"))
        assertEquals("AT 00XXX0000", mask.maskString("AT 16SFD6432"))
        assertEquals("AT 00.00, -00.00.", mask.maskString("AT 36.16, -86.78."))
        // Not positions: a frequency, a time, a signal report.
        assertNull(mask.mask("20m 14.078 at 181320Z SNR -10"))
    }

    @Test fun onlyWholeWordsAreReplaced() {
        // Part of a longer word, or lower case: not a callsign.
        assertNull(mask.mask("Q1ABCdef q1abc xQ1ABC"))
        val alias = mask.alias("Q1ABC")
        assertEquals("Q1ABCdef, $alias.", mask.maskString("Q1ABCdef, Q1ABC."))
    }

    @Test fun everyReplacementKeepsTheTextLength() {
        val text = "Q1ABC>Q2XYZ: MSG TO:Q3XYZ/P GRID FN31PR @GHOSTNET Q4QRP SNR -3"
        val masked = mask.mask(text)!!
        assertEquals(text.length, masked.size)
    }

    /**
     * The main thread and the engine service mask text at the same time. Every thread must see
     * the aliases one thread alone would give, and no two stations may end up sharing one.
     */
    @Test fun maskingFromManyThreadsAtOnceGivesTheSameAliases() {
        val key = ByteArray(32) { (it * 7).toByte() }
        // Six-character calls: their aliases have room enough that none of these collide.
        val calls = (0 until 300).map {
            "Q${it % 10}" + "ABCDEFGHIJ"[it / 10 % 10] + "KLMNOPQRST"[it / 100 % 10] + "UVWXY"[it % 5] + "ABCDEFG"[it % 7]
        }.distinct()
        val texts = calls.map { "$it: @GHOSTNET GRID FN31 SNR -10" }
        val expected = ScreenMask(key).let { m -> texts.map { m.maskString(it) } }
        // The same aliases whichever order stations first appear in, so the threads' order can't matter.
        assertEquals(expected, ScreenMask(key).let { m -> texts.reversed().map { m.maskString(it) } }.reversed())

        val shared = ScreenMask(key)
        val threads = 8
        val start = CyclicBarrier(threads)
        val pool = Executors.newFixedThreadPool(threads)
        try {
            val results = (0 until threads).map { t ->
                pool.submit<List<String>> {
                    start.await()
                    // Each thread walks the stations in its own order, several times over.
                    val order = texts.indices.shuffled(kotlin.random.Random(t))
                    val out = arrayOfNulls<String>(texts.size)
                    repeat(5) { order.forEach { i -> out[i] = shared.maskString(texts[i]) } }
                    out.map { it!! }
                }
            }.map { it.get(30, TimeUnit.SECONDS) }
            results.forEach { assertEquals(expected, it) }
        } finally {
            pool.shutdownNow()
        }
        val aliases = calls.map { shared.alias(it) }
        assertEquals(calls.size, aliases.toSet().size)
    }
}
