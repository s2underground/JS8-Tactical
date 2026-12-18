package com.js8call.example.training

import com.js8call.example.util.CallsignValidator
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.util.Locale
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A scenario file that can't be played, with every problem found (path and what is wrong). */
class ScenarioException(val problems: List<String>) : Exception(problems.joinToString("\n"))

/**
 * Reads a scenario file (JSON, format 1; see docs/training-scenarios.md). Strict on purpose: an
 * author gets every problem at once, named by where it is ("events[12].from: ..."), rather than
 * a scenario that plays wrong. Scenario files can come from anyone (Import), so nothing here
 * trusts them: sizes are capped and every value is checked.
 */
object ScenarioParser {
    const val FORMAT = 1

    /** Bigger than any real scenario (a day of busy traffic is well under 1 MB). */
    const val MAX_BYTES = 4 * 1024 * 1024
    const val MAX_EVENTS = 20_000
    private const val MAX_TEXT = 2_000
    private const val MAX_DURATION_MS = 7L * 24 * 3_600_000

    /** A note placed "after" a transmission comes up this long after its last frame. */
    private const val AFTER_GAP_MS = 2_000L

    private val ID = Regex("[a-z0-9][a-z0-9-]{0,63}")
    private val GRID4 = Regex("[A-R]{2}[0-9]{2}")
    private val CLOCK = Regex("""\+?(?:(\d+):)?(\d{1,2}):(\d{2}(?:\.\d+)?)""")

    fun parse(json: String): Scenario {
        if (json.length > MAX_BYTES) throw ScenarioException(listOf("the file is over ${MAX_BYTES / 1024 / 1024} MB"))
        val root = try {
            JSONObject(json)
        } catch (e: JSONException) {
            throw ScenarioException(listOf("not a JSON scenario file: ${e.message}"))
        }
        return Reader(root).read()
    }

    private class Reader(private val root: JSONObject) {
        private val problems = mutableListOf<String>()

        fun read(): Scenario {
            val format = root.optInt("format", -1)
            if (format != FORMAT) {
                throw ScenarioException(listOf("format: this app reads format $FORMAT scenario files (found ${root.opt("format")})"))
            }
            val id = string(root, "id", "id")
            if (id != null && !ID.matches(id)) problem("id", "lowercase letters, digits and dashes only (e.g. river-flood)")
            val title = string(root, "title", "title")
            val kind = when (root.optString("kind").lowercase(Locale.ROOT)) {
                "fictional" -> Scenario.Kind.FICTIONAL

                "historical" -> Scenario.Kind.HISTORICAL

                else -> {
                    problem("kind", "\"fictional\" or \"historical\"")
                    Scenario.Kind.FICTIONAL
                }
            }
            val summary = string(root, "summary", "summary")
            val disclaimer = optString(root, "disclaimer")
            if (kind == Scenario.Kind.HISTORICAL && disclaimer == null) {
                problem("disclaimer", "a historical scenario must say what is reconstructed and what is invented")
            }

            var startUtcMs: Long? = null
            var timeZone: String? = null
            root.optJSONObject("start")?.let { start ->
                optString(start, "utc")?.let { utc ->
                    startUtcMs = try {
                        Instant.parse(utc).toEpochMilli()
                    } catch (e: DateTimeParseException) {
                        problem("start.utc", "an ISO-8601 UTC time such as 2024-01-15T11:00:00Z")
                        null
                    }
                }
                optString(start, "timeZone")?.let { tz ->
                    timeZone = try {
                        ZoneId.of(tz).id
                    } catch (e: Exception) {
                        problem("start.timeZone", "an IANA time zone such as America/Chicago")
                        null
                    }
                }
            }

            val operator = root.optJSONObject("operator")?.let { op ->
                val call = callsign(op, "call", "operator.call")
                val grid = grid(op, "grid", "operator.grid")
                call?.let { Scenario.Operator(it, grid) }
            }
            val dialHz = if (root.has("dialHz")) {
                root.optLong("dialHz", -1).takeIf { it in 1_000_000L..60_000_000L }
                    ?: null.also { problem("dialHz", "a dial frequency in Hz, e.g. 7078000") }
            } else {
                null
            }
            val groups = array(root, "groups").mapIndexedNotNull { i, v ->
                val g = (v as? String)?.trim()?.uppercase(Locale.ROOT)
                if (g == null || !CallsignValidator.isGroup(g)) {
                    problem("groups[$i]", "a group such as @GHOSTNET")
                    null
                } else {
                    g
                }
            }

            val stations = objects("stations").mapIndexedNotNull { i, s -> station(s, "stations[$i]") }
            val byCall = stations.associateBy { it.call }
            if (byCall.size != stations.size) problem("stations", "a callsign is listed twice")

            val briefing = sections("briefing")
            val debrief = sections("debrief")
            val sources = objects("sources").mapIndexedNotNull { i, s ->
                val t = string(s, "title", "sources[$i].title") ?: return@mapIndexedNotNull null
                val url = optString(s, "url")
                if (url != null && !url.startsWith("https://")) problem("sources[$i].url", "an https:// link")
                Scenario.Source(t, url?.takeIf { it.startsWith("https://") }, optString(s, "note"))
            }

            val rawEvents = objects("events")
            if (rawEvents.isEmpty()) problem("events", "at least one event")
            if (rawEvents.size > MAX_EVENTS) problem("events", "at most $MAX_EVENTS events")
            // Transmissions and band changes first, so a note can be placed "after" a transmission.
            val ids = HashMap<String, Scenario.Event.Transmission>()
            val firstPass = rawEvents.take(MAX_EVENTS).mapIndexed { i, e ->
                if (e.has("note")) {
                    null
                } else {
                    event(e, "events[$i]", byCall, startUtcMs)?.also { ev ->
                        val tid = optString(e, "id")
                        if (tid != null && ev is Scenario.Event.Transmission) {
                            if (ids.put(tid, ev) != null) problem("events[$i].id", "\"$tid\" is used twice")
                        }
                    }
                }
            }
            val notes = rawEvents.take(MAX_EVENTS).mapIndexedNotNull { i, e ->
                e.optJSONObject("note")?.let { note(e, it, "events[$i]", ids, sources.size, startUtcMs) }
            }
            val events = (firstPass.filterNotNull() + notes).sortedBy { it.atMs }

            if (problems.isNotEmpty()) throw ScenarioException(problems.toList())
            return Scenario(
                id = id!!, title = title!!, kind = kind, summary = summary!!, disclaimer = disclaimer,
                startUtcMs = startUtcMs, timeZone = timeZone, operator = operator, dialHz = dialHz,
                groups = groups, stations = stations, briefing = briefing, debrief = debrief,
                sources = sources, events = events
            )
        }

        private fun station(s: JSONObject, path: String): Scenario.Station? {
            val call = callsign(s, "call", "$path.call") ?: return null
            val speed = speedOf(s, "$path.speed") ?: Scenario.Speed.NORMAL
            return Scenario.Station(
                call = call,
                grid = grid(s, "grid", "$path.grid"),
                role = optString(s, "role"),
                hz = hz(s, "$path.hz") ?: 1500f,
                snr = snr(s, "$path.snr") ?: -10,
                speed = speed
            )
        }

        private fun note(
            e: JSONObject,
            n: JSONObject,
            path: String,
            ids: Map<String, Scenario.Event.Transmission>,
            sourceCount: Int,
            startUtcMs: Long?
        ): Scenario.Event.Note? {
            val after = optString(e, "after")
            val at = if (after != null) {
                // Right after the transmission's last frame is heard.
                ids[after]?.let { t -> t.atMs + FrameSplitter.split(t).size * t.speed.periodMs + AFTER_GAP_MS }
                    ?: null.also { problem("$path.after", "no transmission has the id \"$after\"") }
            } else {
                time(e, path, startUtcMs)
            }
            val title = string(n, "title", "$path.note.title")
            val body = string(n, "body", "$path.note.body")
            val cited = buildList {
                if (n.has("source")) add(n.opt("source"))
                n.optJSONArray("sources")?.let { a -> (0 until a.length()).forEach { add(a.opt(it)) } }
            }.mapNotNull { v ->
                (v as? Int)?.takeIf { it in 0 until sourceCount }
                    ?: null.also { problem("$path.note.sources", "numbers of entries in sources (0 is the first)") }
            }
            if (at == null || title == null || body == null) return null
            return Scenario.Event.Note(at, title, body, cited.distinct(), n.optBoolean("pause", false), optString(n, "kind"))
        }

        private fun event(e: JSONObject, path: String, stations: Map<String, Scenario.Station>, startUtcMs: Long?): Scenario.Event? {
            val at = time(e, path, startUtcMs) ?: return null
            if (!e.has("from") && !e.has("raw") && e.has("dialHz")) {
                val hz = e.optLong("dialHz", -1).takeIf { it in 1_000_000L..60_000_000L }
                    ?: return null.also { problem("$path.dialHz", "a dial frequency in Hz, e.g. 3578000") }
                return Scenario.Event.Tune(at, hz)
            }

            val raw = optString(e, "raw")
            val fromField = optString(e, "from")?.uppercase(Locale.ROOT)
            // A raw frame names its sender in its own header ("Q1ABC: @HB HEARTBEAT EM29").
            val from = fromField ?: raw?.substringBefore(':', "")?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            if (from == null) {
                problem("$path.from", "who sends it (or make it a note, or a band change with dialHz)")
                return null
            }
            if (!CallsignValidator.isAmateurCallsign(from)) {
                problem("$path.from", "a callsign")
                return null
            }
            val station = stations[from]
            if (station == null) problem("$path.from", "$from is not in stations")
            val text = raw ?: string(e, "text", "$path.text") ?: return null
            if (text.length > MAX_TEXT) problem("$path.text", "at most $MAX_TEXT characters")
            if (raw != null && !raw.uppercase(Locale.ROOT).startsWith("$from:")) {
                problem("$path.raw", "starts with the sender's call and a colon (\"$from: ...\")")
            }
            val to = optString(e, "to")?.trim()?.uppercase(Locale.ROOT)
            if (to != null && !(CallsignValidator.isGroup(to) || CallsignValidator.isAmateurCallsign(to))) {
                problem("$path.to", "a callsign or a group such as @GHOSTNET")
            }
            val via = array(e, "via").mapIndexedNotNull { i, v ->
                (v as? String)?.trim()?.uppercase(Locale.ROOT)?.takeIf { CallsignValidator.isAmateurCallsign(it) }
                    ?: null.also { problem("$path.via[$i]", "a callsign") }
            }
            val relay = via.isNotEmpty() || e.optBoolean("relay", false)
            if (relay && (to == null || raw != null)) problem("$path.to", "a relay needs a station to go to (and no raw)")
            val lost = array(e, "lostFrames").mapIndexedNotNull { i, v ->
                (v as? Int)?.takeIf { it >= 1 } ?: null.also { problem("$path.lostFrames[$i]", "a frame number, 1 or more") }
            }.toSet()
            return Scenario.Event.Transmission(
                atMs = at,
                from = from,
                to = to,
                text = text,
                raw = raw != null,
                via = via,
                relay = relay,
                hz = hz(e, "$path.hz") ?: station?.hz ?: 1500f,
                snr = snr(e, "$path.snr") ?: station?.snr ?: -10,
                speed = speedOf(e, "$path.speed") ?: station?.speed ?: Scenario.Speed.NORMAL,
                lostFrames = lost
            )
        }

        /**
         * When an event happens: "at", seconds from the start (a number) or an offset such as
         * "1:05:30"; or "time", a wall-clock time with its UTC offset (2022-02-24T05:05:00+02:00),
         * for a scenario with a start time.
         */
        private fun time(o: JSONObject, path: String, startUtcMs: Long?): Long? {
            optString(o, "time")?.let { t ->
                if (startUtcMs == null) {
                    problem("$path.time", "needs start.utc (or use \"at\")")
                    return null
                }
                val ms = try {
                    java.time.OffsetDateTime.parse(t).toInstant().toEpochMilli() - startUtcMs
                } catch (e: DateTimeParseException) {
                    problem("$path.time", "a time with its offset, such as 2022-02-24T05:05:00+02:00")
                    return null
                }
                if (ms < 0 || ms > MAX_DURATION_MS) {
                    problem("$path.time", "between start.utc and 7 days after it")
                    return null
                }
                return ms
            }
            val v = o.opt("at")
            val ms = if (v is Number) (v.toDouble() * 1000).toLong() else (v as? String)?.let { clockMs(it) }
            if (ms == null || ms < 0 || ms > MAX_DURATION_MS) {
                problem("$path.at", "seconds from the start, or a time such as \"1:05:30\" (at most 7 days)")
                return null
            }
            return ms
        }

        private fun clockMs(text: String): Long? {
            val m = CLOCK.matchEntire(text.trim()) ?: return null
            val h = m.groupValues[1].ifEmpty { "0" }.toLong()
            val min = m.groupValues[2].toLong()
            val sec = m.groupValues[3].toDouble()
            if (min > 59 || sec >= 60) return null
            return h * 3_600_000 + min * 60_000 + (sec * 1000).toLong()
        }

        private fun sections(key: String): List<Scenario.Section> = objects(key).mapIndexedNotNull { i, s ->
            val t = string(s, "title", "$key[$i].title")
            val b = string(s, "body", "$key[$i].body")
            if (t != null && b != null) Scenario.Section(t, b) else null
        }

        private fun hz(o: JSONObject, path: String): Float? {
            if (!o.has("hz")) return null
            val v = o.optDouble("hz", Double.NaN)
            if (v.isNaN() || v < 200 || v > 3000) {
                problem(path, "an audio offset in Hz, 200 to 3000")
                return null
            }
            return v.toFloat()
        }

        private fun snr(o: JSONObject, path: String): Int? {
            if (!o.has("snr")) return null
            val v = o.optInt("snr", Int.MIN_VALUE)
            if (v !in -30..30) {
                problem(path, "an SNR in dB, -30 to 30")
                return null
            }
            return v
        }

        private fun speedOf(o: JSONObject, path: String): Scenario.Speed? {
            val name = optString(o, "speed") ?: return null
            return Scenario.Speed.parse(name) ?: null.also { problem(path, "normal, fast, turbo or slow") }
        }

        private fun callsign(o: JSONObject, key: String, path: String): String? {
            val v = string(o, key, path)?.uppercase(Locale.ROOT) ?: return null
            if (!CallsignValidator.isAmateurCallsign(v)) {
                problem(path, "a callsign (use made-up Q-prefix calls such as Q1ABC)")
                return null
            }
            return v
        }

        private fun grid(o: JSONObject, key: String, path: String): String? {
            val v = optString(o, key)?.uppercase(Locale.ROOT) ?: return null
            if (!GRID4.matches(v)) {
                problem(path, "a 4-character grid such as EM29")
                return null
            }
            return v
        }

        private fun string(o: JSONObject, key: String, path: String): String? = optString(o, key) ?: null.also { problem(path, "missing") }

        private fun optString(o: JSONObject, key: String): String? = (o.opt(key) as? String)?.trim()?.takeIf { it.isNotEmpty() }

        private fun array(o: JSONObject, key: String): List<Any?> {
            val a = o.optJSONArray(key) ?: return emptyList()
            return (0 until a.length()).map { a.opt(it) }
        }

        private fun objects(key: String): List<JSONObject> {
            val a: JSONArray = root.optJSONArray(key) ?: return emptyList()
            return (0 until a.length()).mapNotNull { i ->
                a.optJSONObject(i) ?: null.also { problem("$key[$i]", "an object { ... }") }
            }
        }

        private fun problem(path: String, what: String) {
            if (problems.size < 50) problems += "$path: $what"
        }
    }
}
