package com.js8call.example.training

/**
 * Plays a [Scenario] on a clock that can be paused, sped up and skipped ahead. Pure logic with
 * the time passed in, so it is unit-tested without waiting: [TrainingSession] calls [poll] when
 * [msUntilNext] says something is due and hands what comes out to the app.
 *
 * Each frame of a transmission is "decoded" at the end of its slot, one frame period after the
 * one before, as on the air. At more than 1× the slots come faster, but each frame still carries
 * a UTC stamp exactly one period after the frame before it (see [Output.Frame.slotStartMs]), so
 * the app's message assembly, which places frames by their slot, puts them together as it would
 * real traffic.
 */
class ScenarioPlayer(val scenario: Scenario) {

    sealed class Output {
        /** One decoded frame, ready for the receive pipeline. */
        data class Frame(
            val from: String,
            val text: String,
            val type: Int,
            val hz: Float,
            val snr: Int,
            val submode: Int,
            /** Start of the frame's slot (epoch ms), from which the engine's UTC field is made. */
            val slotStartMs: Long
        ) : Output()

        /** A history note comes up. [index]: its position among the scenario's notes. */
        data class Note(val note: Scenario.Event.Note, val index: Int) : Output()

        /** The net moved to another band. */
        data class Tune(val dialHz: Long) : Output()
    }

    private sealed class Item {
        abstract val atMs: Long

        class FrameItem(
            override val atMs: Long,
            val transmission: Int,
            val index: Int,
            /** Frames in the whole transmission, heard or not. */
            val count: Int,
            val frame: FrameSplitter.Frame,
            val event: Scenario.Event.Transmission
        ) : Item()

        class NoteItem(override val atMs: Long, val note: Scenario.Event.Note, val index: Int) : Item()

        class TuneItem(override val atMs: Long, val dialHz: Long) : Item()
    }

    private val items: List<Item> = buildList {
        var notes = 0
        scenario.events.forEachIndexed { n, e ->
            when (e) {
                is Scenario.Event.Note -> add(Item.NoteItem(e.atMs, e, notes++))

                is Scenario.Event.Tune -> add(Item.TuneItem(e.atMs, e.dialHz))

                is Scenario.Event.Transmission -> {
                    val frames = FrameSplitter.split(e)
                    frames.forEachIndexed { i, f ->
                        // Frame numbers in the file count from 1.
                        if (i + 1 !in e.lostFrames) add(Item.FrameItem(e.atMs + (i + 1) * e.speed.periodMs, n, i, frames.size, f, e))
                    }
                }
            }
        }
    }.sortedBy { it.atMs }

    /** All notes, in order, for the History screen. */
    val notes: List<Scenario.Event.Note> = scenario.events.filterIsInstance<Scenario.Event.Note>()

    /** Scenario time when the last frame or note comes. */
    val durationMs: Long = items.lastOrNull()?.atMs ?: 0L

    var speed: Double = 1.0
        private set
    var playing: Boolean = false
        private set

    private var positionMs = 0L
    private var anchorRealMs = 0L
    private var cursor = 0
    private val slotBase = HashMap<Int, Long>()

    /** Notes reached so far (their indexes), for the History screen. */
    var notesReached: Int = 0
        private set

    val finished: Boolean get() = cursor >= items.size

    /** Scenario time now. */
    fun elapsedMs(nowRealMs: Long): Long = if (playing) {
        positionMs + ((nowRealMs - anchorRealMs) * speed).toLong()
    } else {
        positionMs
    }

    fun play(nowRealMs: Long) {
        if (playing || finished) return
        anchorRealMs = nowRealMs
        playing = true
    }

    fun pause(nowRealMs: Long) {
        if (!playing) return
        positionMs = elapsedMs(nowRealMs)
        playing = false
    }

    fun setSpeed(nowRealMs: Long, newSpeed: Double) {
        require(newSpeed > 0 && newSpeed <= MAX_SPEED) { "speed out of range" }
        positionMs = elapsedMs(nowRealMs)
        anchorRealMs = nowRealMs
        speed = newSpeed
    }

    /**
     * Jump to the next thing that happens: the clock moves to it and the following [poll]
     * delivers it. Returns false at the end.
     */
    fun skipToNext(nowRealMs: Long): Boolean {
        val next = items.getOrNull(cursor) ?: return false
        positionMs = maxOf(elapsedMs(nowRealMs), next.atMs)
        anchorRealMs = nowRealMs
        return true
    }

    /**
     * Everything due by now, in order. A note that pauses playback stops the batch there, with
     * the clock held at the note.
     */
    fun poll(nowRealMs: Long): List<Output> {
        val now = elapsedMs(nowRealMs)
        val out = mutableListOf<Output>()
        while (cursor < items.size && items[cursor].atMs <= now) {
            when (val item = items[cursor++]) {
                is Item.FrameItem -> out += frameOutput(item, nowRealMs)

                is Item.TuneItem -> out += Output.Tune(item.dialHz)

                is Item.NoteItem -> {
                    out += Output.Note(item.note, item.index)
                    notesReached = maxOf(notesReached, item.index + 1)
                    if (item.note.pause) {
                        positionMs = item.atMs
                        playing = false
                        break
                    }
                }
            }
        }
        if (finished && playing) {
            positionMs = durationMs
            playing = false
        }
        return out
    }

    /** Real milliseconds until the next item is due, or null when nothing will come by itself. */
    fun msUntilNext(nowRealMs: Long): Long? {
        if (!playing) return null
        val next = items.getOrNull(cursor) ?: return null
        val wait = next.atMs - elapsedMs(nowRealMs)
        return if (wait <= 0) 0 else Math.ceil(wait / speed).toLong()
    }

    private fun frameOutput(item: Item.FrameItem, nowRealMs: Long): Output.Frame {
        val period = item.event.speed.periodMs
        // The first frame heard of a transmission fixes its slots: it was decoded at the end of
        // the slot that just went by. The rest follow one period apart, whatever the speed, so
        // sped up they are stamped ahead of the clock. The app reads a stamp more than a minute
        // ahead as yesterday's (a frame from before midnight), so a long transmission is stamped
        // early enough that no frame is ever more than MAX_AHEAD_MS ahead, at any speed.
        val base = slotBase.getOrPut(item.transmission) {
            val slotOfThis = Math.floorDiv(nowRealMs - (period / speed).toLong(), period) * period
            val early = ((item.count - 1) * period - MAX_AHEAD_MS).coerceAtLeast(0L)
            slotOfThis - item.index * period - early
        }
        return Output.Frame(
            from = item.event.from,
            text = item.frame.text,
            type = item.frame.type,
            hz = item.event.hz,
            snr = item.event.snr,
            submode = item.event.speed.submode,
            slotStartMs = base + item.index * period
        )
    }

    companion object {
        const val MAX_SPEED = 60.0

        /** How far ahead of the clock a frame's slot may be stamped (the app allows under 60 s). */
        const val MAX_AHEAD_MS = 45_000L
        val SPEEDS = listOf(1.0, 2.0, 5.0, 10.0, 30.0, 60.0)
    }
}
