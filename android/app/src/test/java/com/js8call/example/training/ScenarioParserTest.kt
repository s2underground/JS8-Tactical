package com.js8call.example.training

import com.js8call.example.ui.training.TrainingUi
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Scenario files: the bundled ones play, and a broken one says where it is broken. */
@RunWith(RobolectricTestRunner::class)
class ScenarioParserTest {

    private fun problems(json: String): List<String> = try {
        ScenarioParser.parse(json)
        fail("parsed")
        emptyList()
    } catch (e: ScenarioException) {
        e.problems
    }

    private val minimal = """
        { "format": 1, "id": "t", "title": "T", "kind": "fictional", "summary": "S",
          "stations": [ { "call": "Q1ABC", "hz": 1200, "snr": -8, "speed": "fast" } ],
          "events": [ { "at": 30, "from": "Q1ABC", "to": "@RIDGE", "text": "HELLO" } ] }
    """.trimIndent()

    @Test fun everyBundledScenarioPlays() {
        val dir = listOf("src/main/assets/training", "app/src/main/assets/training", "android/app/src/main/assets/training")
            .map(::File).first { it.isDirectory }
        val files = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
        assertTrue(files.isNotEmpty())
        files.forEach { f ->
            val s = ScenarioParser.parse(f.readText())
            assertEquals("${f.name}: the file is named after its id", "${s.id}.json", f.name)
            assertTrue(s.events.isNotEmpty())
            // Only made-up callsigns (the Q prefix is never issued).
            s.stations.forEach { assertTrue(it.call, it.call.startsWith("Q")) }
            s.operator?.let { assertTrue(it.call.startsWith("Q")) }
        }
    }

    @Test fun stationDefaultsFillInEachTransmission() {
        val t = ScenarioParser.parse(minimal).events.single() as Scenario.Event.Transmission
        assertEquals(30_000L, t.atMs)
        assertEquals(1200f, t.hz)
        assertEquals(-8, t.snr)
        assertEquals(Scenario.Speed.FAST, t.speed)
    }

    @Test fun timesCanBeOffsetsOrWallClock() {
        val json = """
            { "format": 1, "id": "t", "title": "T", "kind": "fictional", "summary": "S",
              "start": { "utc": "2022-02-23T16:00:00Z", "timeZone": "Europe/Kyiv" },
              "stations": [ { "call": "Q1ABC" } ],
              "events": [
                { "at": "1:02:03", "from": "Q1ABC", "text": "A" },
                { "time": "2022-02-24T05:05:00+02:00", "id": "m8", "from": "Q1ABC", "to": "@RESNET", "text": "B" },
                { "after": "m8", "note": { "kind": "History", "title": "N", "body": "B" } },
                { "at": 7200, "dialHz": 3578000 }
              ] }
        """.trimIndent()
        val s = ScenarioParser.parse(json)
        assertEquals(listOf(3_723_000L, 7_200_000L, 11 * 3_600_000L + 5 * 60_000L), s.events.map { it.atMs }.take(3))
        val note = s.events.filterIsInstance<Scenario.Event.Note>().single()
        // Header and one data frame, 15 s each, then a short gap.
        assertEquals(11 * 3_600_000L + 5 * 60_000L + 30_000L + 2_000L, note.atMs)
        assertEquals("History", note.kind)
        assertEquals(3_578_000L, s.events.filterIsInstance<Scenario.Event.Tune>().single().dialHz)
    }

    @Test fun problemsAreAllReportedWithWhereTheyAre() {
        val json = """
            { "format": 1, "id": "Bad Id", "title": "T", "kind": "historical", "summary": "S",
              "stations": [ { "call": "Q1ABC", "grid": "FN31PR" } ],
              "events": [
                { "at": "99:99", "from": "Q1ABC", "text": "A" },
                { "at": 1, "from": "Q9ZZZ", "text": "B" },
                { "at": 2, "note": { "title": "N" } },
                { "after": "nope", "note": { "title": "N", "body": "B" } }
              ] }
        """.trimIndent()
        val p = problems(json)
        listOf("id:", "disclaimer:", "stations[0].grid:", "events[0].at:", "events[1].from:", "events[2].note.body:", "events[3].after:")
            .forEach { where -> assertTrue("$where in $p", p.any { it.startsWith(where) }) }
    }

    @Test fun aShipsOwnTimeCanBeAFixedOffset() {
        // Titanic's clocks were 2 h 58 min behind Greenwich; no IANA zone has that.
        val json = minimal.replace(
            "\"stations\"",
            "\"start\": { \"utc\": \"1912-04-15T02:38:00Z\", \"timeZone\": \"-02:58\" }, \"stations\""
        )
        val s = ScenarioParser.parse(json)
        assertEquals("-02:58", s.timeZone)
        assertEquals("23:40", TrainingUi.clock(s, 0, short = true))
    }

    @Test fun otherFormatsAndNonJsonAreRefused() {
        assertTrue(problems("""{ "format": 2 }""").single().startsWith("format:"))
        assertTrue(problems("not json").single().startsWith("not a JSON"))
    }
}
