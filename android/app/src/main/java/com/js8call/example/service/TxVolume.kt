package com.js8call.example.service

import android.content.Context
import android.media.AudioManager

/**
 * Android's media volume scales the audio the app sends to the radio. Turned down, the radio keys
 * up and sends next to nothing: an X6200 sat at 0 W for an evening of troubleshooting until the
 * tablet's volume went up one step. Every send logs the volume, and a low one gets a reminder.
 * Nothing here holds a send back.
 */
object TxVolume {
    enum class Level { OK, LOW, MUTED, FIXED }

    data class Reading(val index: Int, val max: Int, val fixed: Boolean) {
        val level: Level get() = level(index, max, fixed)

        /** "1/15", or that the device sets it itself */
        fun describe(): String = if (fixed) "fixed by the device" else "$index/$max"
    }

    /** At or under this share of the range counts as low (3 of 15 steps) */
    private const val LOW_SHARE = 0.2

    /** The setting that turns the reminder off; the log line stays */
    const val PREF_REMINDER = "tx_volume_reminder"

    fun level(index: Int, max: Int, fixed: Boolean): Level = when {
        fixed -> Level.FIXED
        max <= 0 -> Level.OK
        index <= 0 -> Level.MUTED
        index <= max * LOW_SHARE -> Level.LOW
        else -> Level.OK
    }

    fun read(context: Context): Reading? = runCatching {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        Reading(am.getStreamVolume(AudioManager.STREAM_MUSIC), am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), am.isVolumeFixed)
    }.getOrNull()

    /** The log and diagnostics line: what goes to the radio and how loud Android lets it be */
    fun logLine(reading: Reading?, outputName: String): String = when (reading) {
        null -> "TX audio: media volume unknown on $outputName"

        else -> "TX audio: media volume ${reading.describe()} on $outputName" +
            when (reading.level) {
                Level.MUTED -> " (muted: the radio gets no audio)"
                Level.LOW -> " (low: the radio may get too little audio)"
                else -> ""
            }
    }

    /** Whether a send should bring up the reminder */
    fun remind(reading: Reading?, enabled: Boolean): Boolean =
        enabled && reading != null && (reading.level == Level.MUTED || reading.level == Level.LOW)
}
