package com.js8call.example.training

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.edit
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.preference.PreferenceManager
import com.js8call.example.BuildConfig
import com.js8call.example.util.quietly
import java.util.Locale

/**
 * The scenario being played in the JS8-Training build, one for the whole app. Main thread only.
 *
 * The engine service is the "radio": while the receiver is on it [attach]es a sink that feeds
 * each frame into its normal receive path (the same one real decodes take), so Traffic, Digest,
 * the map, the Inbox and store-and-forward all work on scenario traffic as they would on the air.
 * Playback runs only while the receiver is on; the trainee's play/pause choice is kept apart
 * from that ([State.wantPlaying]) so switching the receiver off and on carries on where it was.
 */
object TrainingSession {
    private const val TAG = "TrainingSession"
    const val PREF_SCENARIO = "training_scenario"
    const val PREF_POPUPS = "training_popups"
    const val PREF_BAR_HIDDEN = "training_bar_hidden"

    /** True in the JS8-Training build: no radio, no transmitter, scenario traffic only. */
    val enabled: Boolean get() = BuildConfig.TRAINING

    data class State(
        val scenario: Scenario? = null,
        /** Frames are coming in now. */
        val playing: Boolean = false,
        /** The trainee pressed play (playback runs when the receiver is on too). */
        val wantPlaying: Boolean = false,
        /** The receiver (the service's scenario radio) is on. */
        val radioOn: Boolean = false,
        val elapsedMs: Long = 0L,
        val durationMs: Long = 0L,
        val speed: Double = 1.0,
        val finished: Boolean = false,
        /** How many of the scenario's notes have come up so far. */
        val notesReached: Int = 0
    )

    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val _state = MutableLiveData(State())
    val state: LiveData<State> get() = _state

    /** The note to show now, or null. The screen calls [dismissNote] when it is closed. */
    private val _note = MutableLiveData<Scenario.Event.Note?>(null)
    val note: LiveData<Scenario.Event.Note?> get() = _note
    private val pendingNotes = ArrayDeque<Scenario.Event.Note>()

    private var player: ScenarioPlayer? = null

    /** What the engine service gives the scenario: its receive path and its dial. */
    interface Radio {
        /** One frame, decoded as if off the air. */
        fun frame(frame: ScenarioPlayer.Output.Frame)

        /** The net moved band: tune the dial. */
        fun tune(dialHz: Long)
    }

    private var sink: Radio? = null
    private var wantPlaying = false
    private var appContext: Context? = null

    private val tick = object : Runnable {
        override fun run() = step()
    }

    // ------------------------------------------------------------------ radio (the engine service)

    /** The receiver came on: frames go to [radio] from now on. */
    fun attach(context: Context, radio: Radio) {
        appContext = context.applicationContext
        sink = radio
        if (player == null) restoreSelection(context)
        player?.scenario?.dialHz?.let { if (player?.elapsedMs(now()) == 0L) radio.tune(it) }
        resumeIfWanted()
        publish()
    }

    /** The receiver went off: playback holds where it is. */
    fun detach() {
        sink = null
        player?.pause(now())
        handler.removeCallbacks(tick)
        publish()
    }

    // ------------------------------------------------------------------ controls (the screen)

    /** Pick a scenario: it starts from the beginning, paused, with the trainee's station set up for it. */
    fun select(context: Context, scenario: Scenario) {
        appContext = context.applicationContext
        handler.removeCallbacks(tick)
        player = ScenarioPlayer(scenario)
        wantPlaying = false
        pendingNotes.clear()
        _note.value = null
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        prefs.edit { putString(PREF_SCENARIO, scenario.id) }
        setUpStation(context, scenario)
        scenario.dialHz?.let { sink?.tune(it) }
        // A fresh start: last run's traffic would muddle this one.
        quietly { com.js8call.example.ui.traffic.TrafficViewModel.of(context).clear() }
        publish()
    }

    fun play() {
        val p = player ?: return
        if (p.finished) return
        wantPlaying = true
        resumeIfWanted()
        publish()
    }

    fun pause() {
        wantPlaying = false
        player?.pause(now())
        handler.removeCallbacks(tick)
        publish()
    }

    fun setSpeed(speed: Double) {
        val p = player ?: return
        p.setSpeed(now(), speed)
        reschedule()
        publish()
    }

    /** Jump to the next message or note. */
    fun skipToNext() {
        val p = player ?: return
        if (!p.skipToNext(now())) return
        if (sink != null) step() else publish()
    }

    /** Start the current scenario again from the top. */
    fun restart(context: Context) {
        val scenario = player?.scenario ?: return
        val speed = player?.speed ?: 1.0
        select(context, scenario)
        player?.setSpeed(now(), speed)
        publish()
    }

    /** The trainee closed the note on screen. A note that paused playback lets it go on. */
    fun dismissNote() {
        pendingNotes.removeFirstOrNull()
        _note.value = pendingNotes.firstOrNull()
        if (_note.value == null) resumeIfWanted()
        publish()
    }

    /** Tell the screens to redraw (a display setting changed). */
    fun refresh() = publish()

    /** Notes that have come up so far, for the History screen. */
    fun notesSoFar(): List<Scenario.Event.Note> {
        val p = player ?: return emptyList()
        return p.notes.take(p.notesReached)
    }

    // ------------------------------------------------------------------ playback

    private fun resumeIfWanted() {
        val p = player ?: return
        if (!wantPlaying || sink == null || _note.value?.pause == true || p.finished) return
        p.play(now())
        reschedule()
    }

    private fun step() {
        val p = player ?: return
        val s = sink
        if (s != null) {
            for (out in p.poll(now())) {
                when (out) {
                    is ScenarioPlayer.Output.Frame -> try {
                        s.frame(out)
                    } catch (e: Exception) {
                        // One bad frame must not stop the scenario.
                        Log.e(TAG, "scenario frame failed: ${out.text}", e)
                    }

                    is ScenarioPlayer.Output.Note -> showNote(out.note)

                    is ScenarioPlayer.Output.Tune -> s.tune(out.dialHz)
                }
            }
        }
        if (p.finished) wantPlaying = false
        reschedule()
        publish()
    }

    private fun showNote(note: Scenario.Event.Note) {
        val ctx = appContext
        val popups = ctx == null || PreferenceManager.getDefaultSharedPreferences(ctx).getBoolean(PREF_POPUPS, true)
        // With pop-ups off a pausing note still pauses, or the trainee would miss what it is for.
        if (!popups && !note.pause) return
        pendingNotes.addLast(note)
        if (_note.value == null) _note.value = note
    }

    private fun reschedule() {
        handler.removeCallbacks(tick)
        val p = player ?: return
        if (!p.playing) return
        // At least once a second, so the clock on screen moves.
        val wait = (p.msUntilNext(now()) ?: 1_000L).coerceIn(0L, 1_000L)
        handler.postDelayed(tick, wait)
    }

    private fun publish() {
        val p = player
        val now = now()
        _state.value = State(
            scenario = p?.scenario,
            playing = p?.playing == true,
            wantPlaying = wantPlaying,
            radioOn = sink != null,
            elapsedMs = p?.elapsedMs(now)?.coerceAtMost(p.durationMs) ?: 0L,
            durationMs = p?.durationMs ?: 0L,
            speed = p?.speed ?: 1.0,
            finished = p?.finished == true,
            notesReached = p?.notesReached ?: 0
        )
    }

    private fun restoreSelection(context: Context) {
        val id = PreferenceManager.getDefaultSharedPreferences(context).getString(PREF_SCENARIO, null) ?: return
        val scenario = ScenarioLibrary.find(context, id) ?: return
        player = ScenarioPlayer(scenario)
        setUpStation(context, scenario)
    }

    /** The trainee's call, grid, band and groups for this scenario (the training app's own settings). */
    private fun setUpStation(context: Context, scenario: Scenario) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        prefs.edit {
            scenario.operator?.let { op ->
                putString("callsign", op.call)
                op.grid?.let { putString("grid", it) }
            }
            scenario.dialHz?.let { putString("last_frequency", it.toString()) }
            if (scenario.groups.isNotEmpty()) {
                val mine = prefs.getString("my_groups", "").orEmpty().split(',', ' ', ';')
                    .map { it.trim().uppercase(Locale.ROOT) }.filter { it.isNotEmpty() }
                putString("my_groups", (mine + scenario.groups.filterNot { it in mine }).joinToString(","))
            }
        }
    }

    /** Wall clock, the same one the app stamps received frames with (tests drive it themselves). */
    @androidx.annotation.VisibleForTesting
    internal var clock: () -> Long = { System.currentTimeMillis() }

    private fun now() = clock()
}
