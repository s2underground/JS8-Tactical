package com.js8call.example.service

import java.util.Locale
import kotlin.math.abs

/**
 * After a frequency is set over CAT, the radio's own dial reading says whether it went there.
 * Issue #124: a 7,110 MHz entry (typed as kHz) was logged "Frequency set" while the radio stayed
 * on 7.078 MHz; nothing told the operator why picking it did nothing.
 */
object DialReadback {

    /** Radios round to their tuning step (10 Hz on many); anything past this is a different dial. */
    const val TOLERANCE_HZ = 1_000L

    /** Wait before a second reading when the first was elsewhere (a band change still settling). */
    const val SETTLE_MS = 300L

    sealed interface Result {
        /** The radio reads what was asked for (within [TOLERANCE_HZ]). */
        data class Confirmed(val dialHz: Long) : Result

        /** The radio couldn't be read back (not every rig or link answers); nothing is known. */
        data object Unknown : Result

        /** The radio reads another frequency: it didn't go where it was sent. */
        data class Elsewhere(val dialHz: Long) : Result
    }

    fun check(askedHz: Long, readHz: Long?): Result = when {
        readHz == null || readHz <= 0 -> Result.Unknown
        abs(readHz - askedHz) <= TOLERANCE_HZ -> Result.Confirmed(readHz)
        else -> Result.Elsewhere(readHz)
    }

    /** 7078000 → "7.078"; 7110000000 → "7110". */
    fun mhz(hz: Long): String = String.format(Locale.US, "%.6f", hz / 1_000_000.0).trimEnd('0').trimEnd('.')
}
