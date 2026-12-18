package com.js8call.example.training

import com.js8call.example.service.RelayProtocol
import com.js8call.example.util.Js8Commands
import java.util.Locale

/**
 * Splits a scenario transmission into the frames a receiver would decode, so scripted traffic
 * arrives frame by frame like real JS8: a directed first frame ("FROM: TO " or "FROM: TO MSG "),
 * then data frames, the last one flagged.
 *
 * The data frames are cut by JS8's Huffman code lengths (varicode.cpp's hufftable: 69 bits of
 * text per frame). Real JS8 also tries its dictionary compression and keeps whichever packs more,
 * so a real transmission is often a frame or two shorter; for training that difference doesn't
 * matter. Stored-message commands (MSG, MSG TO:, QUERY ...) get the checksum JS8Call adds, so the
 * Inbox shows them as intact.
 */
object FrameSplitter {

    /** One frame as the engine reports it: text and JS8 frame flags (bit 0 first, bit 1 last, bit 2 data). */
    data class Frame(val text: String, val type: Int)

    const val FIRST = 1
    const val LAST = 2
    const val DATA = 4

    /** Bits of text a data frame carries (72 bits less the 2-bit data-frame prefix, strictly fewer). */
    private const val DATA_BITS = 69

    /** Code length in bits of each character in JS8's Huffman table (varicode.cpp). */
    private val CODE_BITS: Map<Char, Int> = buildMap {
        put(' ', 2)
        put('E', 3)
        "TA".forEach { put(it, 4) }
        "OINSHR".forEach { put(it, 5) }
        "DLCUMWFGY".forEach { put(it, 6) }
        "PB.VK-+?!\"X0J1Q2Z35".forEach { put(it, 7) }
        "49867/".forEach { put(it, 8) }
    }

    /** Characters outside the table are sent escaped in real JS8; count them as expensive. */
    private const val OTHER_BITS = 12

    fun split(event: Scenario.Event.Transmission): List<Frame> {
        val from = event.from.uppercase(Locale.ROOT)
        val text = event.text.trim().uppercase(Locale.ROOT).replace(Regex("\\s+"), " ")
        if (event.raw) return listOf(Frame(text, FIRST or LAST))
        val to = event.to?.trim()?.uppercase(Locale.ROOT)

        if (event.relay && to != null) {
            // "FROM: FIRST> NEXT>...TO>text CHK": the first hop is the directed frame's target.
            val chain = event.via.map { it.uppercase(Locale.ROOT) } + to
            val payload = (chain.drop(1).joinToString("") { "$it>" } + text).trim()
            return assemble("$from: ${chain.first()}> ", "$payload ${RelayProtocol.checksum16(payload)}")
        }

        if (to == null) {
            // Free text: the first frame carries the sender's call, the text follows.
            return assemble("$from: ", text)
        }
        val match = Js8Commands.matchAt(text)
        val number = match?.let { Js8Commands.COMMANDS[it.command.uppercase(Locale.ROOT)] }
        if (match != null && number != null && number !in Js8Commands.BUFFERED && fitsDirected(match.command, match.payload)) {
            // A command that fits the directed frame itself: SNR -12, ACK, HEARTBEAT SNR -9, GRID? ...
            return listOf(Frame("$from: $to $text", FIRST or LAST))
        }
        if (match != null && number != null) {
            // The command rides in the first frame and its text follows in data frames.
            val name = match.command.uppercase(Locale.ROOT)
            val payload = match.payload.trim()
            val body = if (Js8Commands.CHECKSUMMED[number] == 16 && payload.isNotEmpty() && to != "@APRSIS") {
                "$payload ${RelayProtocol.checksum16(payload)}"
            } else {
                payload
            }
            return assemble("$from: $to $name ", body)
        }
        return assemble("$from: $to ", text)
    }

    /** The data part of [text] cut into frames by Huffman code length. */
    fun chunks(text: String): List<String> {
        val out = mutableListOf<String>()
        val current = StringBuilder()
        var bits = 0
        for (c in text) {
            val cost = CODE_BITS[c] ?: OTHER_BITS
            if (bits + cost > DATA_BITS && current.isNotEmpty()) {
                out += current.toString()
                current.clear()
                bits = 0
            }
            current.append(c)
            bits += cost
        }
        if (current.isNotEmpty()) out += current.toString()
        return out
    }

    private fun assemble(header: String, data: String): List<Frame> {
        val parts = chunks(data)
        if (parts.isEmpty()) return listOf(Frame(header.trimEnd(), FIRST or LAST))
        return buildList {
            add(Frame(header, FIRST))
            parts.forEachIndexed { i, part -> add(Frame(part, if (i == parts.lastIndex) DATA or LAST else DATA)) }
        }
    }

    /** A directed frame carries a command and at most a short number or grid. */
    private fun fitsDirected(name: String, argument: String): Boolean {
        val arg = argument.trim()
        if (arg.isEmpty()) return true
        val upper = name.uppercase(Locale.ROOT)
        return when (upper) {
            "SNR", "HEARTBEAT SNR" -> arg.matches(Regex("[-+]?\\d{1,2}"))
            "HEARTBEAT", "HB", "CQ" -> arg.matches(Regex("[A-R]{2}\\d{2}"))
            else -> false
        }
    }
}
