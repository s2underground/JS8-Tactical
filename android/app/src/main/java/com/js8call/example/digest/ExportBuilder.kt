package com.js8call.example.digest

import com.js8call.example.ai.AiPrompt
import com.js8call.example.reports.Reports
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Plain-text exports from the Digest, for the operator to keep:
 * - the complete raw log: every transmission heard or sent in the period, as received;
 * - the roll-up: only the longer reports, heard in full, each once (relayed copies merged),
 *   with short traffic (heartbeats, SNR requests, acks) and garbled messages left out. A long report
 *   with one or two frames missing is kept and marked (operator, 11-21: don't throw out a whole
 *   paragraph because part of a sentence is missing); […] shows the gap.
 * Times are UTC. Nothing is summarised or reworded: this is the record.
 */
object ExportBuilder {

    data class Entry(
        val timeMs: Long,
        /** true = sent by this station. */
        val tx: Boolean,
        val sender: String?,
        val recipient: String?,
        val body: String,
        val snr: Int? = null,
        val laneHz: Float? = null,
        val complete: Boolean = true,
        val missingFrames: Int = 0,
        val copies: Int = 1
    )

    data class Header(val myCall: String, val sinceMs: Long, val nowMs: Long, val periodLabel: String, val sanitized: Boolean = false)

    // ------------------------------------------------------------------ sanitizing

    /** Amateur callsign shape: prefix, a digit, 1–4 letters, optional /suffix (grids like EN52 don't match). */
    private val CALL = Regex("(?<![A-Z0-9/])(?:[A-Z]{1,2}|[0-9][A-Z]|[A-Z][0-9])[0-9][A-Z]{1,4}(?:/[A-Z0-9]{1,4})?(?![A-Z0-9])")
    const val MY_LABEL = "MY-STATION"

    /**
     * Every callsign replaced by a label: the same station keeps the same label ("STATION-3")
     * throughout the file, so relays and independent sources still read correctly. Calls are
     * replaced in the sender and recipient fields and anywhere in the message text, including
     * non-standard calls that were heard as a sender or recipient. Groups (@GHOSTNET) and the
     * rest of the text, grids and positions included, are left as they were.
     */
    fun sanitize(h: Header, entries: List<Entry>): Pair<Header, List<Entry>> {
        val labels = LinkedHashMap<String, String>()
        val my = base(h.myCall)
        if (my.isNotEmpty()) labels[my] = MY_LABEL
        fun label(call: String): String {
            val b = base(call)
            return labels.getOrPut(b) { if (b == my) MY_LABEL else "STATION-${labels.values.count { it != MY_LABEL } + 1}" }
        }
        val sorted = entries.sortedBy { it.timeMs }
        // Calls heard as sender/recipient, longest first so KF4ABC is replaced before a shorter call inside it.
        val known = sorted.flatMap { listOfNotNull(it.sender, it.recipient) }.filterNot { it.startsWith("@") }
            .map { base(it.uppercase()) }.filter { it.length >= 3 }.distinct().sortedByDescending { it.length }
        known.forEach { label(it) }
        // One pass for every call heard as a sender or recipient (longest first), then any other call-shaped word.
        val knownRe = if (known.isEmpty()) {
            null
        } else {
            Regex(
                "(?<![A-Z0-9/])(" + known.joinToString("|") {
                    Regex.escape(it)
                } + ")(?:/[A-Z0-9]{1,4})?(?![A-Z0-9])",
                RegexOption.IGNORE_CASE
            )
        }
        fun clean(text: String): String {
            val t = knownRe?.replace(text) { m -> label(m.groupValues[1].uppercase()) } ?: text
            return CALL.replace(t) { m -> if (m.value in labels.values) m.value else label(m.value) }
        }
        fun field(v: String?): String? = v?.let { if (it.startsWith("@")) it else label(it.uppercase()) }
        val out = entries.map { e ->
            e.copy(sender = field(e.sender), recipient = field(e.recipient), body = clean(e.body))
        }
        return h.copy(myCall = "", sanitized = true) to out
    }

    private fun base(call: String): String = call.trim().uppercase().split('/').maxByOrNull { p ->
        if (p.any { it.isDigit() } &&
            p.any { it.isLetter() }
        ) {
            p.length + 10
        } else {
            p.length
        }
    }.orEmpty()

    /** Below this a complete message is short traffic, not a report (same line as the Digest's bulletins). */
    const val REPORT_CHARS = 80
    private const val WRAP = 76

    private fun utc(pattern: String) = SimpleDateFormat(pattern, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    private fun full(ms: Long) = utc("yyyy-MM-dd HH:mm:ss'Z'").format(Date(ms))
    private fun short(ms: Long) = utc("dd MMM yyyy HH:mm'Z'").format(Date(ms))
    private fun hhmm(ms: Long) = utc("dd MMM HH:mm'Z'").format(Date(ms))

    fun fileName(rollup: Boolean, nowMs: Long, myCall: String, sanitized: Boolean = false): String = listOf(
        "js8tactical",
        myCall.ifBlank { null }.takeUnless { sanitized },
        if (rollup) "rollup" else "raw-log",
        if (sanitized) "sanitized" else null,
        utc("yyyyMMdd-HHmm'Z'").format(Date(nowMs))
    )
        .filterNotNull().joinToString("-") { it.replace(Regex("[^A-Za-z0-9-]"), "") } + ".txt"

    private fun StringBuilder.title(name: String, h: Header) {
        appendLine("JS8-Tactical $name")
        if (h.myCall.isNotBlank()) appendLine("Station:   ${h.myCall}")
        appendLine("Period:    ${short(h.sinceMs)} to ${short(h.nowMs)} (${h.periodLabel})")
        appendLine("Exported:  ${full(h.nowMs)}")
        if (h.sanitized) {
            appendLine("Sanitized: every callsign replaced with a label (STATION-n; $MY_LABEL is this station).")
            appendLine("           The same station has the same label throughout this file. Groups, grids,")
            appendLine("           positions and the rest of each message are unchanged.")
        }
    }

    // ------------------------------------------------------------------ raw log

    fun rawLog(h: Header, entries: List<Entry>): String = buildString {
        val list = entries.filter { it.timeMs in h.sinceMs..h.nowMs }.sortedBy { it.timeMs }
        title("raw log", h)
        appendLine("Contents:  every transmission heard or sent, oldest first, exactly as decoded.")
        appendLine("           [...] marks frames that were not heard.")
        appendLine("Count:     ${list.count { !it.tx }} received, ${list.count { it.tx }} sent")
        appendLine()
        list.forEach { e ->
            val parts =
                mutableListOf(
                    full(e.timeMs),
                    if (e.tx) "TX" else "RX",
                    "${e.sender ?: if (e.tx) {
                        h.myCall.ifBlank {
                            if (h.sanitized) MY_LABEL else "me"
                        }
                    } else {
                        "?"
                    }} > ${e.recipient ?: "(none)"}"
                )
            e.snr?.let { parts += "SNR ${if (it > 0) "+" else ""}$it" }
            e.laneHz?.let { parts += "${it.toInt()} Hz" }
            if (!e.tx) {
                parts +=
                    if (e.complete) "complete" else "INCOMPLETE (${e.missingFrames} frame${if (e.missingFrames == 1) "" else "s"} missing)"
            }
            if (e.copies > 1) parts += "${e.copies} copies"
            appendLine(parts.joinToString("  "))
            appendLine("    ${e.body.trim().replace(Regex("\\s*\\n\\s*"), " ")}")
        }
        if (list.isEmpty()) appendLine("(Nothing heard or sent in this period.)")
    }

    // ------------------------------------------------------------------ roll-up

    /** Most frames a long report may be missing and still go in the roll-up. */
    const val MAX_MISSING = 2

    private fun whole(e: Entry) = e.complete && e.missingFrames == 0 && !e.body.contains("[…]")
    private fun readable(body: String) = body.replace("[…]", " ").replace(Regex("\\s+"), " ").trim()

    /** A longer report heard in full: what goes into the roll-up. */
    fun isReport(e: Entry): Boolean = !e.tx && e.sender != null && (whole(e) || (!e.complete && e.missingFrames in 1..MAX_MISSING)) &&
        (readable(e.body).length >= REPORT_CHARS || Reports.parse(e.body) != null)

    private data class Item(val first: Entry, val all: List<Entry>)

    /** Text before the first gap, normalised, for matching a partial copy to a whole one. */
    private fun lead(body: String) = norm(body.substringBefore("[…]"))
    private fun norm(s: String) = s.uppercase().replace(Regex("[^A-Z0-9]+"), " ").trim()

    fun rollup(h: Header, entries: List<Entry>): String = buildString {
        val heard = entries.filter { !it.tx && it.timeMs in h.sinceMs..h.nowMs }
        val reports = heard.filter { isReport(it) }
        // Identical text from different stations is one report passed on by relays.
        val grouped = reports.groupBy { AiPrompt.key(AiPrompt.bulletinBody(it.body)) }.values.map { it.sortedBy { e -> e.timeMs } }
        // A partial copy of a report also heard whole (a relay, a repeat) is folded into the whole one.
        val wholeTexts = grouped.filter { g -> g.any { whole(it) } }.map { g -> norm(g.first { whole(it) }.body) }
        val (partialGroups, wholeGroups) = grouped.partition { g -> g.none { whole(it) } }
        val folded = partialGroups.filter { g ->
            val l = lead(g.first().body)
            l.length >= 40 && wholeTexts.any { it.contains(l) }
        }
        val items = (wholeGroups + (partialGroups - folded.toSet()))
            .map { g -> Item(g.firstOrNull { whole(it) } ?: g.first(), g) }
            .sortedBy { it.first.timeMs }
        val short = heard.count { !isReport(it) && it.complete && it.missingFrames == 0 && it.sender != null }
        val garbled = heard.size - reports.size - short
        val merged = reports.size - items.size
        val partial = items.count { !whole(it.first) }

        title("roll-up", h)
        appendLine("Contents:  longer reports, oldest first, as received.")
        appendLine(
            "           ${items.size} report${s(items.size)}" +
                (if (merged > 0) " ($merged relayed or repeated cop${if (merged == 1) "y" else "ies"} merged)" else "") + "."
        )
        if (partial > 0) appendLine("           $partial with one or two frames missing, marked INCOMPLETE; [...] shows the gap.")
        appendLine("Left out:  $short short message${s(short)} (heartbeats, SNR requests, acks, short calls),")
        appendLine("           $garbled garbled message${s(garbled)} (more than $MAX_MISSING frames missing, or the start not heard).")
        appendLine("           The raw log export has everything.")
        appendLine()
        if (items.isEmpty()) appendLine("(No longer reports heard in full in this period.)")
        items.forEachIndexed { i, it ->
            val e = it.first
            appendLine("=".repeat(WRAP))
            appendLine(
                "[${i + 1}]  ${short(e.timeMs)}   ${e.sender} > ${e.recipient ?: "(none)"}" +
                    (e.snr?.let { s -> "   SNR ${if (s > 0) "+" else ""}$s" } ?: "")
            )
            val others = it.all.drop(1)
            val relays = others.filter { o -> o.sender != e.sender }
            val repeats = others.size - relays.size + it.all.sumOf { o -> o.copies - 1 }
            if (relays.isNotEmpty()) {
                appendLine(
                    "     Also heard from: " +
                        relays.distinctBy { o -> o.sender }.joinToString(", ") { o -> "${o.sender} (${hhmm(o.timeMs)})" }
                )
            }
            if (repeats > 0) appendLine("     Heard $repeats more time${s(repeats)} from ${e.sender}")
            if (!whole(
                    e
                )
            ) {
                appendLine(
                    "     INCOMPLETE: ${if (e.missingFrames > 0) {
                        "${e.missingFrames} frame${s(
                            e.missingFrames
                        )} missing"
                    } else {
                        "part missing"
                    }}, marked [...] in the text"
                )
            }
            appendLine()
            wrap(e.body.trim().replace("[…]", "[...]")).forEach { line -> appendLine(line) }
            appendLine()
        }
    }

    private fun s(n: Int) = if (n == 1) "" else "s"

    /** Word-wrap for reading in any text editor; very long words are left whole. */
    fun wrap(text: String, width: Int = WRAP): List<String> = text.split('\n').flatMap { para ->
        val out = ArrayList<String>()
        var line = StringBuilder()
        para.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.forEach { w ->
            if (line.isNotEmpty() && line.length + 1 + w.length > width) {
                out += line.toString()
                line = StringBuilder()
            }
            if (line.isNotEmpty()) line.append(' ')
            line.append(w)
        }
        out += line.toString()
        out
    }
}
