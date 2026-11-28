package com.js8call.example.service

import java.nio.charset.StandardCharsets

/**
 * Splits a Kenwood-style CAT reply stream ("FA00007078000;ID;…") into messages without their ';'.
 * Bytes arrive from the radio in arbitrary chunks; an unterminated run longer than [maxPending]
 * characters is dropped so a misbehaving radio can't grow it without bound. Pure logic: unit-tested
 * and fuzzed (`CatFramerFuzz`).
 */
class CatFramer(private val maxPending: Int = DEFAULT_MAX_PENDING) {
    private val input = StringBuilder()

    /** Pending characters not yet ended by ';'. */
    val pending: Int @Synchronized get() = input.length

    @Synchronized
    fun feed(data: ByteArray): List<String> {
        input.append(String(data, StandardCharsets.US_ASCII))
        val out = ArrayList<String>()
        while (true) {
            val end = input.indexOf(";")
            if (end < 0) break
            out += input.substring(0, end)
            input.delete(0, end + 1)
        }
        if (input.length > maxPending) input.setLength(0)
        return out
    }

    @Synchronized
    fun reset() = input.setLength(0)

    companion object {
        const val DEFAULT_MAX_PENDING = 4_096

        /** The frequency in an "FA…" reply, if it is one with a usable number. */
        fun frequencyHz(message: String): Long? =
            if (message.startsWith("FA") && message.length > 2) message.substring(2).toLongOrNull()?.takeIf { it > 0 } else null
    }
}
