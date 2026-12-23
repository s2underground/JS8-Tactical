package com.js8call.example

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.js8call.example.util.quietly

/**
 * What the receiver was doing, left with Android so it comes back in the app's
 * exit record ([android.app.ApplicationExitInfo.getProcessStateSummary], Android 11+).
 *
 * Without it the problem report could only say whether the receiver was switched
 * on when the report was made, and that setting can stay on after the receiver
 * itself has stopped (gave up waiting for the radio, a start that was refused,
 * Android restarting the app with no screen). Field report (build 326): "Closed by
 * Android: low memory · idle in background, no receiver service · receiver
 * switched on: yes". Android saw no receiver service, so the receiver was not
 * running when the app was closed; the setting was out of date.
 */
object ReceiverStateRecord {
    enum class State(val code: String, val words: String, val active: Boolean) {
        ON("on", "running", true),
        STARTING("starting", "starting", true),
        WAITING("waiting", "waiting for the radio's USB audio to come back", true),
        ERROR("error", "failed to start", false),
        OFF("off", "off", false),
        GAVE_UP("gaveup", "off: the radio's USB audio did not come back in time", false),
        REFUSED("refused", "off: a start was refused while the last run was still closing", false),
        RESTART_OFFERED("restart", "off: Android had closed the app; restart offered in a notification", false),
        CLOSED("closed", "off: receiver service closed", false)
    }

    /** A decoded record: the state and when it began. */
    data class Snapshot(val state: State, val sinceMs: Long)

    private const val PREFIX = "rx1"

    internal fun encode(state: State, sinceMs: Long): ByteArray = "$PREFIX|${state.code}|$sinceMs".toByteArray(Charsets.US_ASCII)

    /** Null for no record (older builds, Android 10 and earlier) or one this build doesn't know. */
    internal fun decode(bytes: ByteArray?): Snapshot? {
        if (bytes == null || bytes.size > 64) return null
        val parts = String(bytes, Charsets.US_ASCII).split('|')
        if (parts.size != 3 || parts[0] != PREFIX) return null
        val state = State.values().firstOrNull { it.code == parts[1] } ?: return null
        val since = parts[2].toLongOrNull() ?: return null
        return Snapshot(state, since)
    }

    @Volatile private var last: State? = null

    /** Tell Android what the receiver is doing now. Cheap; repeats of the same state are skipped. */
    fun note(context: Context, state: State) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || last == state) return
        last = state
        quietly {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.setProcessStateSummary(encode(state, System.currentTimeMillis()))
        }
    }

    /** The receiver service is closing. Keeps the reason it went off, if one was already recorded. */
    fun closed(context: Context) {
        if (last?.active == false) return
        note(context, State.CLOSED)
    }
}
