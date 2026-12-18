package com.js8call.example.training

import com.js8call.example.rollup.RollupEngine
import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Playback clock: timing, speed, pause, notes and the slot stamps the app assembles frames by. */
class ScenarioPlayerTest {
    private fun tx(at: Long, text: String, hz: Float = 1500f, lost: Set<Int> = emptySet(), from: String = "Q1ABC") =
        Scenario.Event.Transmission(at, from, "@RIDGE", text, false, emptyList(), false, hz, -10, Scenario.Speed.NORMAL, lost)

    private fun scenario(vararg events: Scenario.Event) = Scenario(
        id = "t", title = "T", kind = Scenario.Kind.FICTIONAL, summary = "s", disclaimer = null, startUtcMs = null,
        timeZone = null, operator = null, dialHz = null, groups = emptyList(), stations = emptyList(), briefing = emptyList(),
        debrief = emptyList(), sources = emptyList(), events = events.toList()
    )

    private val t0 = 1_700_000_000_000L

    @Test fun framesArriveOnePeriodApartAtNormalSpeed() {
        val p = ScenarioPlayer(scenario(tx(10_000, "HELLO THERE EVERYONE ON THE RIDGE NET TODAY")))
        p.play(t0)
        assertTrue(p.poll(t0 + 24_999).isEmpty())
        // The header frame is decoded at the end of its 15 s slot.
        assertEquals(1, p.poll(t0 + 25_000).size)
        assertEquals(15_000L, p.msUntilNext(t0 + 25_000))
        assertEquals(1, p.poll(t0 + 40_000).size)
    }

    @Test fun speedCompressesTheWait() {
        val p = ScenarioPlayer(scenario(tx(100_000, "HI")))
        p.setSpeed(t0, 10.0)
        p.play(t0)
        // 115 s of scenario time at 10x: 11.5 s.
        assertEquals(11_500L, p.msUntilNext(t0))
        assertEquals(1, p.poll(t0 + 11_500).size)
    }

    @Test fun pausedTimeDoesNotCount() {
        val p = ScenarioPlayer(scenario(tx(0, "HI")))
        p.play(t0)
        p.pause(t0 + 5_000)
        assertNull(p.msUntilNext(t0 + 100_000))
        assertTrue(p.poll(t0 + 100_000).isEmpty())
        p.play(t0 + 100_000)
        assertEquals(10_000L, p.msUntilNext(t0 + 100_000))
    }

    @Test fun aPausingNoteHoldsTheClockAtTheNote() {
        val note = Scenario.Event.Note(5_000, "Read me", "body", emptyList(), pause = true)
        val p = ScenarioPlayer(scenario(note, tx(6_000, "HI")))
        p.play(t0)
        val out = p.poll(t0 + 60_000)
        assertEquals(listOf<ScenarioPlayer.Output>(ScenarioPlayer.Output.Note(note, 0)), out)
        assertFalse(p.playing)
        assertEquals(5_000L, p.elapsedMs(t0 + 60_000))
        assertEquals(1, p.notesReached)
    }

    @Test fun skipJumpsToTheNextItem() {
        val p = ScenarioPlayer(scenario(tx(3_600_000, "HI")))
        p.play(t0)
        // To the header frame, then the data frame after it.
        assertTrue(p.skipToNext(t0 + 1_000))
        assertEquals(1, p.poll(t0 + 1_000).size)
        assertTrue(p.skipToNext(t0 + 2_000))
        assertEquals(1, p.poll(t0 + 2_000).size)
        assertTrue(p.finished)
        assertFalse(p.skipToNext(t0 + 3_000))
    }

    @Test fun lostFramesAreNotHeardButKeepTheirSlot() {
        val p = ScenarioPlayer(scenario(tx(0, "ONE TWO THREE FOUR FIVE SIX SEVEN EIGHT NINE TEN", lost = setOf(2))))
        p.setSpeed(t0, 30.0)
        p.play(t0)
        val frames = p.poll(t0 + 3_600_000).filterIsInstance<ScenarioPlayer.Output.Frame>()
        val all = FrameSplitter.split(tx(0, "ONE TWO THREE FOUR FIVE SIX SEVEN EIGHT NINE TEN"))
        assertEquals(all.size - 1, frames.size)
        assertEquals(30_000L, frames[1].slotStartMs - frames[0].slotStartMs)
    }

    @Test fun atHighSpeedTheAppStillAssemblesTheWholeMessage() {
        val text = "WARMING CENTER OPEN AT FIRE HALL 1200 TO 2000, BRING MEDS AND CHARGERS. COTS, WATER AND COFFEE FOR EVERYONE"
        val p = ScenarioPlayer(scenario(tx(0, text), tx(20_000, "SECOND STATION ALSO TALKING NOW", hz = 900f, from = "Q2ABC")))
        p.setSpeed(t0, 1.0)
        p.play(t0)
        val rollup = RollupEngine()
        var now = t0
        var steps = 0
        while (!p.finished) {
            now += p.msUntilNext(now) ?: break
            if (++steps == 3) p.setSpeed(now, 60.0)
            p.poll(now).filterIsInstance<ScenarioPlayer.Output.Frame>().forEach { f ->
                assertTrue("never stamped a minute ahead", f.slotStartMs < now + 60_000)
                rollup.addFrame(RollupEngine.Frame(utc(f.slotStartMs), f.hz, f.type, f.text, f.snr, f.submode, now), now)
            }
        }
        rollup.tick(now + 120_000)
        val messages = rollup.messages()
        assertEquals(messages.joinToString { "${it.sender} ${it.frames.map { f -> f?.text }}" }, 2, messages.size)
        val first = messages.first { it.sender == "Q1ABC" }
        assertTrue(first.isComplete)
        assertEquals(text, first.bodyText.trim())
    }

    private fun utc(ms: Long): Int {
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = ms }
        return c.get(Calendar.HOUR_OF_DAY) * 10000 + c.get(Calendar.MINUTE) * 100 + c.get(Calendar.SECOND)
    }
}
