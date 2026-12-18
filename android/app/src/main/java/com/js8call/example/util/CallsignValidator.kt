package com.js8call.example.util

import java.util.Locale

object CallsignValidator {
    private val baseCallsign = Regex("(?:[A-Z]{1,3}\\d[A-Z]{1,4}|\\d[A-Z]{1,3}\\d[A-Z]{1,4}|[A-Z]\\d\\d[A-Z]{1,4})")
    private val groupShape = Regex("@[A-Z0-9](?:[A-Z0-9/]*[A-Z0-9])?")
    private val callsignChars = Regex("[A-Z0-9/]+")

    fun isAmateurCallsign(value: String): Boolean {
        val token = value.trim().uppercase(Locale.US)
        if (token.length !in 3..12 || !token.matches(callsignChars)) return false

        return token.split('/').any { baseCallsign.matches(it) }
    }

    /** One callsign without prefix or suffix, like "Q1ABC" (not "Q1ABC/P", "P" or "VE3"). Upper case only. */
    fun isBaseCallsign(value: String): Boolean = baseCallsign.matches(value)

    /** An @group the engine can encode, like @ALLCALL or @DX/NA. */
    fun isGroup(value: String): Boolean {
        val token = value.trim().uppercase(Locale.US)
        return groupShape.matches(token) && token.count { it != '/' } <= 9
    }

    /**
     * The same station: the same callsign including any prefix or suffix. "Q1ABC/P" and "Q1ABC"
     * are two stations (a portable and its home station), so a message between them is allowed.
     */
    fun sameStation(a: String, b: String): Boolean {
        val first = normalize(a)
        return first.isNotEmpty() && first == normalize(b)
    }

    /**
     * Whether [call] (who a frame is to, or who sent it) is this station, by desktop JS8Call's
     * rule (mainwindow.cpp: to == my_callsign or to == base_callsign(my_callsign)): our full
     * callsign, or its base when ours has a prefix or suffix. A portable "Q1ABC/P" still answers
     * to "Q1ABC"; the home station "Q1ABC" does not answer to "Q1ABC/P".
     */
    fun isMe(myCall: String, call: String): Boolean {
        val me = normalize(myCall)
        val other = normalize(call)
        return me.isNotEmpty() && other.isNotEmpty() && (other == me || other == base(me))
    }

    /** The callsign without prefix or suffix: the longest part between slashes. */
    fun base(value: String): String = normalize(value).split('/').maxByOrNull { it.length }.orEmpty()

    private fun normalize(value: String): String = value.trim().uppercase(Locale.US)
}
