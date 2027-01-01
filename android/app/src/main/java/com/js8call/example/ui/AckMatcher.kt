package com.js8call.example.ui

import com.js8call.example.service.RelayProtocol
import com.js8call.example.util.CallsignValidator
import com.js8call.example.util.Js8Commands

/**
 * Works out which sent message an incoming ACK answers, for the double tick in a thread.
 *
 * JS8's ACK ("THEM: ME ACK") doesn't say what it acknowledges, so it goes by who and when: the
 * newest message to that station which finished sending within [windowMs] and hasn't been
 * acknowledged yet. Newest first because an ACK follows its message at once; an older message
 * still waiting is one whose ACK was never heard.
 *
 * Only MSG and MSG TO: count, the commands JS8 stations acknowledge by themselves (with
 * auto-reply on). No ACK means "not heard back", never "not received".
 *
 * Plain Kotlin, unit-tested (AckMatcherTest). Kept in memory: a message sent before the app was
 * closed keeps its single tick.
 */
class AckMatcher(private val windowMs: Long = WINDOW_MS) {
    private data class Waiting(val messageId: Long, val station: String, val sentMs: Long)

    private val waiting = ArrayDeque<Waiting>()

    /** A saved message went out in full. [text] and [directed] as queued for the engine. */
    fun sent(messageId: Long, text: String, directed: String?, now: Long) {
        expire(now)
        waiting += Waiting(messageId, storedFor(text, directed) ?: return, now)
    }

    /** One decoded frame. Returns the id of the message it acknowledges to [myCall], if any. */
    fun heard(frame: String, myCall: String, now: Long): Long? {
        expire(now)
        if (waiting.isEmpty()) return null
        val d = RelayProtocol.parseDirectedCommand(frame) ?: return null
        if (d.command != Js8Commands.CMD_ACK || !CallsignValidator.isMe(myCall, d.to)) return null
        // "ACK -12" was how old versions answered a heartbeat.
        if (REPORT.containsMatchIn(d.payload)) return null
        // "Q1ABC/P" and "Q1ABC/2" are two stations; but a portable also answers to its home call.
        val match = waiting.lastOrNull { CallsignValidator.sameStation(it.station, d.from) }
            ?: waiting.lastOrNull { CallsignValidator.isMe(d.from, it.station) }
            ?: return null
        waiting.remove(match)
        return match.messageId
    }

    private fun expire(now: Long) {
        waiting.removeAll { now - it.sentMs > windowMs }
    }

    companion object {
        /** Long enough for a slow-speed reply that waited its turn; a later ACK is about something else. */
        const val WINDOW_MS = 30 * 60_000L

        private val REPORT = Regex("""^[+-]?\d""")
        private val STORED = setOf(Js8Commands.CMD_MSG, Js8Commands.CMD_MSG_TO)

        /** The one station [text] asks to store a message, or null (ordinary text, or a whole group). */
        internal fun storedFor(text: String, directed: String?): String? {
            val t = text.trim()
            val bare = Js8Commands.matchAt(t)
            val (to, command) = if (bare != null) {
                directed?.trim().orEmpty() to bare.command
            } else {
                t.substringBefore(' ') to Js8Commands.matchAt(t.substringAfter(' ', ""))?.command
            }
            return to.takeIf { command in STORED && it.isNotEmpty() && !it.startsWith("@") }
        }
    }
}
